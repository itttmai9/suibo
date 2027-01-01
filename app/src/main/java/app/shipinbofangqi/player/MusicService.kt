package app.shipinbofangqi.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import org.json.JSONArray
import org.json.JSONObject

/**
 * 音乐播放引擎（单例）+ 后台播放服务。
 *
 * 架构：MusicEngine 持有唯一的 ExoPlayer 和队列状态（Compose state，界面直接读）；
 * MusicService 是 MediaSessionService，负责通知栏/锁屏控制和前台服务保活。
 * 界面和服务用的是同一个播放器，所以通知栏按钮和界面状态永远一致。
 * 设置/歌单/收藏/最近都存在自己的 prefs 文件 "music" 里。
 */

// ---- prefs "music" ----

object MusicPrefs {
    const val FILE = "music"
    const val KEY_SHUFFLE = "shuffle"
    const val KEY_LOOP = "loop"
    const val KEY_SORT = "sort"
    const val KEY_LYRICS_PREFER_LRC = "lyrics_prefer_lrc"
    const val KEY_REMEMBER_QUEUE = "remember_queue"
    const val KEY_PLAYLISTS = "playlists"
    const val KEY_FAVORITES = "favorites"
    const val KEY_RECENT = "recent"
    const val KEY_QUEUE = "queue"
    const val KEY_QUEUE_INDEX = "queue_index"
    const val KEY_QUEUE_POSITION = "queue_position"
    const val KEY_EQ_ENABLED = "eq_enabled"
    const val KEY_EQ_PRESET = "eq_preset"
    const val KEY_EQ_LEVELS = "eq_levels"
    /** 用户自己填过的定时分钟数，下次打开时预填。 */
    const val KEY_CUSTOM_SLEEP_MINUTES = "custom_sleep_minutes"
    const val KEY_MANUAL_SONGS = "manual_songs"

    fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

// ---- 歌曲 JSON（歌单/队列持久化用）----

internal fun songToJson(song: SongItem): JSONObject = JSONObject().apply {
    put("id", song.id)
    put("uri", song.uriString)
    put("title", song.title)
    put("artist", song.artist)
    put("album", song.album)
    put("albumId", song.albumId)
    put("folderName", song.folderName)
    put("folderPath", song.folderPath)
    put("durationMs", song.durationMs)
    put("sizeBytes", song.sizeBytes)
    put("dateAddedSec", song.dateAddedSec)
    put("mimeType", song.mimeType)
    put("filePath", song.filePath)
}

internal fun songFromJson(o: JSONObject): SongItem = SongItem(
    id = o.optString("id"),
    uriString = o.optString("uri"),
    title = o.optString("title"),
    artist = o.optString("artist"),
    album = o.optString("album"),
    albumId = o.optLong("albumId"),
    folderName = o.optString("folderName"),
    folderPath = o.optString("folderPath"),
    durationMs = o.optLong("durationMs"),
    sizeBytes = o.optLong("sizeBytes"),
    dateAddedSec = o.optLong("dateAddedSec"),
    mimeType = o.optString("mimeType"),
    filePath = o.optString("filePath"),
)

// ---- 歌单 / 收藏 / 最近（持久化 + Compose 状态，单例共享）----

class MusicStore private constructor(context: Context) {
    private val prefs = MusicPrefs.prefs(context)

    var playlists by mutableStateOf(loadPlaylists())
        private set
    var favoriteIds by mutableStateOf(loadIdSet(MusicPrefs.KEY_FAVORITES))
        private set
    var recentIds by mutableStateOf(loadIdList(MusicPrefs.KEY_RECENT))
        private set
    /** 手动添加 / 外部打开过的歌：系统音乐表扫不到（比如 Download 里）也留在列表里。 */
    var manualSongs by mutableStateOf(loadManualSongs())
        private set

    fun addManualSong(song: SongItem) {
        if (song.uriString.isBlank() || song.id.startsWith("demo-")) return
        manualSongs = mergeSongLists(listOf(song), manualSongs).take(200)
        saveManualSongs()
    }

    fun removeManualSong(uriString: String) {
        if (manualSongs.none { it.uriString == uriString }) return
        manualSongs = manualSongs.filter { it.uriString != uriString }
        saveManualSongs()
    }

    private fun loadManualSongs(): List<SongItem> {
        val s = prefs.getString(MusicPrefs.KEY_MANUAL_SONGS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(s)
            List(arr.length()) { songFromJson(arr.getJSONObject(it)) }
                .filter { it.uriString.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    private fun saveManualSongs() {
        val arr = JSONArray()
        manualSongs.forEach { arr.put(songToJson(it)) }
        prefs.edit().putString(MusicPrefs.KEY_MANUAL_SONGS, arr.toString()).apply()
    }

    fun isFavorite(songId: String): Boolean = songId in favoriteIds

    fun toggleFavorite(songId: String) {
        favoriteIds = toggleFavoriteId(favoriteIds, songId)
        saveIdSet(MusicPrefs.KEY_FAVORITES, favoriteIds)
    }

    fun recordRecent(songId: String) {
        if (songId.isBlank() || songId.startsWith("demo-")) return
        recentIds = pushRecentId(recentIds, songId)
        saveIdList(MusicPrefs.KEY_RECENT, recentIds)
    }

    fun clearRecent() {
        recentIds = emptyList()
        prefs.edit().remove(MusicPrefs.KEY_RECENT).apply()
    }

    fun createPlaylist(name: String): Playlist? {
        val id = "pl-${System.currentTimeMillis()}"
        val next = createPlaylist(playlists, id, name)
        if (next == playlists) return null
        playlists = next
        savePlaylists()
        return next.last()
    }

    fun renamePlaylist(id: String, newName: String) {
        playlists = renamePlaylist(playlists, id, newName)
        savePlaylists()
    }

    fun deletePlaylist(id: String) {
        playlists = deletePlaylist(playlists, id)
        savePlaylists()
    }

    fun addToPlaylist(playlistId: String, songId: String) {
        playlists = addSongToPlaylist(playlists, playlistId, songId)
        savePlaylists()
    }

    fun removeFromPlaylist(playlistId: String, songId: String) {
        playlists = removeSongFromPlaylist(playlists, playlistId, songId)
        savePlaylists()
    }

    private fun loadPlaylists(): List<Playlist> {
        val s = prefs.getString(MusicPrefs.KEY_PLAYLISTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(s)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val ids = o.optJSONArray("songIds")
                    add(
                        Playlist(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            songIds = if (ids == null) emptyList()
                            else List(ids.length()) { ids.optString(it) },
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun savePlaylists() {
        val arr = JSONArray()
        playlists.forEach { pl ->
            arr.put(JSONObject().apply {
                put("id", pl.id)
                put("name", pl.name)
                put("songIds", JSONArray(pl.songIds))
            })
        }
        prefs.edit().putString(MusicPrefs.KEY_PLAYLISTS, arr.toString()).apply()
    }

    private fun loadIdSet(key: String): Set<String> = loadIdList(key).toSet()

    private fun loadIdList(key: String): List<String> {
        val s = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(s)
            List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    private fun saveIdSet(key: String, ids: Set<String>) = saveIdList(key, ids.toList())

    private fun saveIdList(key: String, ids: List<String>) {
        prefs.edit().putString(key, JSONArray(ids).toString()).apply()
    }

    companion object {
        @Volatile
        private var instance: MusicStore? = null

        fun get(context: Context): MusicStore =
            instance ?: synchronized(this) {
                instance ?: MusicStore(context.applicationContext).also { instance = it }
            }
    }
}

// ---- 均衡器 ----

/**
 * 均衡器到底能不能用，要分清三种情况，不能一探失败就说「不支持」：
 * - NOT_CHECKED：还没在真正播放时试过（比如还没播过歌）。界面只能说「播放时可调节」。
 * - READY：已经确认能用（探到了波段，或已挂到播放器上）。
 * - UNSUPPORTED：播放中拿真实的 audioSessionId 建均衡器也失败了，才是真不支持。
 */
enum class EqAvailability { NOT_CHECKED, READY, UNSUPPORTED }

/**
 * 系统均衡器（android.media.audiofx.Equalizer）。
 * 挂在播放器的 audioSessionId 上，真实生效；开关/预设/各波段增益持久化到 prefs "music"。
 *
 * 注意：拿全局 session 0 探波段（Equalizer(0, 0)）在很多手机上需要
 * MODIFY_AUDIO_SETTINGS 权限，没这个权限会直接抛异常——这不代表手机不支持均衡器，
 * 只能说明「还没法提前探」。所以探失败时保持 NOT_CHECKED，等真正播放、
 * 拿到播放器自己的 audioSessionId 时再建（那条路不需要这个权限），
 * 用户先调好的开关/增益都存着，挂上时自动套用。
 */
object EqualizerController {
    var availability by mutableStateOf(EqAvailability.NOT_CHECKED)
        private set
    /** 已确认可用（探到波段或已挂上播放器）。 */
    val available: Boolean get() = availability == EqAvailability.READY
    /** 是否已真正挂在播放器上（没挂上时调的值先存着，播放时自动生效）。 */
    var attached by mutableStateOf(false)
        private set
    var enabled by mutableStateOf(false)
        private set
    /** -1 = 自定义（手动调过滑杆）。 */
    var presetIndex by mutableIntStateOf(-1)
        private set
    var presetNames by mutableStateOf<List<String>>(emptyList())
        private set
    var bandFreqsMilliHz by mutableStateOf<List<Int>>(emptyList())
        private set
    var levels by mutableStateOf<List<Int>>(emptyList())
        private set
    var minLevel by mutableIntStateOf(-1500)
        private set
    var maxLevel by mutableIntStateOf(1500)
        private set

    private var equalizer: Equalizer? = null
    private var attachedSessionId: Int = 0
    private var presetLevelsCache: List<List<Int>> = emptyList()
    private var appContext: Context? = null

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) {
            // 还没确认能不能用时，每次进设置/打开均衡器都再探一次：
            // 权限或系统状态变了就能自己恢复，不会一直卡在「没确认」。
            if (availability == EqAvailability.NOT_CHECKED && equalizer == null) probe()
            return
        }
        appContext = context.applicationContext
        val prefs = MusicPrefs.prefs(context)
        enabled = prefs.getBoolean(MusicPrefs.KEY_EQ_ENABLED, false)
        presetIndex = prefs.getInt(MusicPrefs.KEY_EQ_PRESET, -1)
        levels = prefs.getString(MusicPrefs.KEY_EQ_LEVELS, null)
            ?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()
        probe()
    }

    /**
     * 探波段/预设长什么样（不挂到任何正在播放的声音上，探完立刻释放、全程 disabled）。
     * 探不到不等于不支持：全局 session 0 在没 MODIFY_AUDIO_SETTINGS 权限的手机上
     * 建不出来，这时保持 NOT_CHECKED，等播放时用播放器的 session 再试。
     */
    @Synchronized
    private fun probe() {
        if (availability != EqAvailability.NOT_CHECKED) return
        val eq = runCatching { Equalizer(0, 0) }.getOrNull() ?: return
        try {
            runCatching { eq.enabled = false }
            readShape(eq)
            readPresetLevels(eq)
            if (bandFreqsMilliHz.isNotEmpty()) {
                availability = EqAvailability.READY
                // 把持久化的增益对齐到实际波段数
                levels = eqLevelsForPreset(levels, bandFreqsMilliHz.size, minLevel, maxLevel)
            }
        } catch (e: Throwable) {
            // 探的过程中出错同样不下结论，等播放时用真实 session 再试
        } finally {
            runCatching { eq.release() }
        }
    }

    private fun readShape(eq: Equalizer) {
        val bands = eq.numberOfBands.toInt()
        bandFreqsMilliHz = (0 until bands).map { eq.getCenterFreq(it.toShort()) }
        val range = eq.bandLevelRange
        if (range != null && range.size >= 2) {
            minLevel = range[0].toInt()
            maxLevel = range[1].toInt()
        }
        presetNames = (0 until eq.numberOfPresets.toInt()).map { preset ->
            localizePresetName(runCatching { eq.getPresetName(preset.toShort()) }.getOrNull() ?: "")
        }
    }

    private fun readPresetLevels(eq: Equalizer) {
        presetLevelsCache = (0 until eq.numberOfPresets.toInt()).map { preset ->
            runCatching {
                eq.usePreset(preset.toShort())
                (0 until eq.numberOfBands.toInt()).map { band ->
                    eq.getBandLevel(band.toShort()).toInt()
                }
            }.getOrDefault(emptyList())
        }
    }

    /**
     * 播放器拿到 audioSessionId 后调用，把均衡器真正挂上去，并套用存好的设置。
     * [duringPlayback] 为 true 时建失败才判定为真不支持；还没开始播放时失败
     * 可能只是 session 还没就绪，保持原状态，等播放开始时再重试（见 MusicEngine）。
     */
    @Synchronized
    fun attach(sessionId: Int, duringPlayback: Boolean = false) {
        if (sessionId == 0 || sessionId == C.AUDIO_SESSION_ID_UNSET) return
        if (equalizer != null && attachedSessionId == sessionId) return
        detach()
        val eq = runCatching { Equalizer(0, sessionId) }.getOrNull()
        if (eq == null) {
            if (duringPlayback) availability = EqAvailability.UNSUPPORTED
            return
        }
        equalizer = eq
        attachedSessionId = sessionId
        val ok = runCatching {
            readShape(eq)
            if (presetLevelsCache.isEmpty()) {
                // 之前探预设失败过（比如 session 0 不让建），现在挂上了补读一遍；
                // usePreset 会改动设备上的增益，下面 applyToDevice 会把存好的值套回去
                readPresetLevels(eq)
            }
            applyToDevice()
            bandFreqsMilliHz.isNotEmpty()
        }.getOrDefault(false)
        if (ok) {
            availability = EqAvailability.READY
            attached = true
        } else {
            detach()
            if (duringPlayback) availability = EqAvailability.UNSUPPORTED
        }
    }

    @Synchronized
    fun detach() {
        runCatching { equalizer?.release() }
        equalizer = null
        attachedSessionId = 0
        attached = false
        // availability 和波段形状保留：服务重建/换 session 后重新 attach 即可，
        // 不能因为暂时没挂上就又变回「不支持」或「没确认」。
    }

    private fun applyToDevice() {
        val eq = equalizer ?: return
        runCatching {
            levels = eqLevelsForPreset(levels, bandFreqsMilliHz.size, minLevel, maxLevel)
            levels.forEachIndexed { band, level ->
                eq.setBandLevel(band.toShort(), level.toShort())
            }
            eq.enabled = enabled
        }
    }

    @Synchronized
    fun setEqEnabled(value: Boolean) {
        enabled = value
        persist()
        runCatching { equalizer?.enabled = value }
    }

    @Synchronized
    fun setBandLevel(band: Int, level: Int) {
        if (band !in levels.indices) return
        val clamped = clampEqLevel(level, minLevel, maxLevel)
        levels = levels.toMutableList().also { it[band] = clamped }
        presetIndex = -1
        persist()
        runCatching { equalizer?.setBandLevel(band.toShort(), clamped.toShort()) }
    }

    @Synchronized
    fun applyPreset(index: Int) {
        val presetLevels = presetLevelsCache.getOrNull(index) ?: return
        presetIndex = index
        levels = eqLevelsForPreset(presetLevels, bandFreqsMilliHz.size, minLevel, maxLevel)
        persist()
        applyToDevice()
    }

    @Synchronized
    fun resetLevels() {
        presetIndex = -1
        levels = List(bandFreqsMilliHz.size) { 0 }
        persist()
        applyToDevice()
    }

    private fun persist() {
        val ctx = appContext ?: return
        MusicPrefs.prefs(ctx).edit()
            .putBoolean(MusicPrefs.KEY_EQ_ENABLED, enabled)
            .putInt(MusicPrefs.KEY_EQ_PRESET, presetIndex)
            .putString(MusicPrefs.KEY_EQ_LEVELS, levels.joinToString(","))
            .apply()
    }

    private fun localizePresetName(name: String): String = when (name.trim().lowercase()) {
        "normal" -> "正常"
        "classical" -> "古典"
        "dance" -> "舞曲"
        "flat" -> "平直"
        "folk" -> "民谣"
        "heavy metal" -> "重金属"
        "hip hop" -> "嘻哈"
        "jazz" -> "爵士"
        "pop" -> "流行"
        "rock" -> "摇滚"
        else -> name.ifBlank { "预设" }
    }
}

// ---- 播放引擎 ----

object MusicEngine {
    var queue by mutableStateOf<List<SongItem>>(emptyList())
        private set
    var currentIndex by mutableIntStateOf(-1)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var shuffle by mutableStateOf(false)
        private set
    var loopMode by mutableStateOf(LoopMode.LIST)
        private set
    /** 定时关闭截止时间（System.currentTimeMillis），0 = 没开。 */
    var sleepDeadlineMs by mutableLongStateOf(0L)
        private set
    /** 「播完这首就停」。 */
    var sleepAfterCurrent by mutableStateOf(false)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set

    val currentSong: SongItem? get() = queue.getOrNull(currentIndex)
    val hasQueue: Boolean get() = queue.isNotEmpty() && currentIndex in queue.indices

    private var player: ExoPlayer? = null
    private var appContext: Context? = null
    private var consecutiveErrors = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tickerRunning = false
    private var tickCount = 0

    private val sleepRunnable = Runnable {
        sleepDeadlineMs = 0L
        pause()
    }

    private val ticker = object : Runnable {
        override fun run() {
            val p = player
            if (p != null) {
                positionMs = p.currentPosition.coerceAtLeast(0L)
                val d = p.duration
                durationMs = if (d == C.TIME_UNSET || d < 0) {
                    currentSong?.durationMs ?: 0L
                } else d
                tickCount++
                // 记住队列时，每约 5 秒把进度落盘一次，杀进程也不丢太远
                if (tickCount % 10 == 0 && isPlaying) saveQueueState()
            }
            if (tickerRunning) mainHandler.postDelayed(this, 500L)
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
            if (playing) {
                // 真正开始播放了：均衡器还没挂上就用真实 session 再试一次
                // （之前没播时探不到/挂不上都不算「不支持」，这里失败才算）
                player?.let { EqualizerController.attach(it.audioSessionId, duringPlayback = true) }
            } else {
                saveQueueState()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val p = player ?: return
            val previousIndex = currentIndex
            currentIndex = p.currentMediaItemIndex
            positionMs = 0L
            durationMs = currentSong?.durationMs ?: 0L
            consecutiveErrors = 0
            currentSong?.let { song ->
                appContext?.let { MusicStore.get(it).recordRecent(song.id) }
            }
            if (sleepAfterCurrent &&
                ((reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                    previousIndex != currentIndex) ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            ) {
                // 上一首自然播完切过来了：停在这一首开头
                sleepAfterCurrent = false
                p.pause()
                p.seekTo(0L)
            }
            saveQueueState()
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) {
                isPlaying = false
                positionMs = durationMs
                if (sleepAfterCurrent) sleepAfterCurrent = false
                saveQueueState()
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            // session 变了（播放器重建等）就把均衡器迁到新 session 上，存好的设置自动套用
            EqualizerController.attach(audioSessionId, duringPlayback = isPlaying)
        }

        override fun onPlayerError(error: PlaybackException) {
            val p = player ?: return
            consecutiveErrors++
            val song = currentSong
            val badIndex = currentIndex
            // 文件已删/播不了：把这首从队列和手动列表清掉，不残留播放条
            if (song != null) {
                appContext?.let { MusicStore.get(it).removeManualSong(song.uriString) }
            }
            if (badIndex in queue.indices) {
                queue = queue.toMutableList().also { it.removeAt(badIndex) }
                runCatching { p.removeMediaItem(badIndex) }
            }
            if (queue.isEmpty()) {
                currentIndex = -1
                isPlaying = false
                positionMs = 0L
                durationMs = 0L
                runCatching { p.stop() }
                runCatching { p.clearMediaItems() }
                lastError = "「${song?.title ?: "这首歌"}」文件已不存在，已清理"
                saveQueueState()
                appContext?.let { runCatching { it.stopService(Intent(it, MusicService::class.java)) } }
            } else {
                currentIndex = p.currentMediaItemIndex.coerceIn(0, queue.lastIndex)
                lastError = "「${song?.title ?: "这首歌"}」播不了，已跳过"
                runCatching { p.prepare(); p.play() }
                saveQueueState()
            }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else mainHandler.post(block)
    }

    /** 初始化（读设置、均衡器）。多次调用无害。 */
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val prefs = MusicPrefs.prefs(context)
        shuffle = prefs.getBoolean(MusicPrefs.KEY_SHUFFLE, false)
        loopMode = LoopMode.entries.firstOrNull {
            it.name == prefs.getString(MusicPrefs.KEY_LOOP, LoopMode.LIST.name)
        } ?: LoopMode.LIST
        // 播放速度已删，固定 1.0：旧版本存的倍速直接清掉，不再生效
        prefs.edit().remove("speed").remove("custom_speed").apply()
        EqualizerController.init(context)
    }

    @Synchronized
    internal fun ensurePlayer(context: Context): ExoPlayer {
        init(context)
        player?.let { return it }
        val ctx = context.applicationContext
        val exo = ExoPlayer.Builder(ctx)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        exo.addListener(listener)
        exo.shuffleModeEnabled = shuffle
        exo.repeatMode = repeatModeOf(loopMode)
        exo.setPlaybackSpeed(1.0f) // 音乐固定 1.0 倍速
        player = exo
        if (exo.audioSessionId != 0 && exo.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
            EqualizerController.attach(exo.audioSessionId)
        }
        // 服务被销毁后重建播放器时，把之前的队列装回去（暂停状态）
        if (queue.isNotEmpty() && exo.mediaItemCount == 0) {
            exo.setMediaItems(
                queue.map { mediaItemOf(it) },
                currentIndex.coerceIn(0, queue.lastIndex),
                positionMs,
            )
            exo.prepare()
            exo.playWhenReady = false
        }
        startTicker()
        return exo
    }

    private fun repeatModeOf(mode: LoopMode): Int = when (mode) {
        LoopMode.OFF -> Player.REPEAT_MODE_OFF
        LoopMode.SINGLE -> Player.REPEAT_MODE_ONE
        LoopMode.LIST -> Player.REPEAT_MODE_ALL
    }

    private fun mediaItemOf(song: SongItem): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artist.ifBlank { null })
            .setAlbumTitle(song.album.ifBlank { null })
        if (song.albumId > 0) {
            metadata.setArtworkUri(
                Uri.parse("content://media/external/audio/albumart/${song.albumId}")
            )
        }
        return MediaItem.Builder()
            .setUri(song.uriString)
            .setMediaId(song.id)
            .setMediaMetadata(metadata.build())
            .build()
    }

    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        mainHandler.post(ticker)
    }

    private fun ensureServiceStarted(context: Context) {
        val intent = Intent(context, MusicService::class.java)
        runCatching { ContextCompat.startForegroundService(context, intent) }
            .onFailure {
                // 后台启动前台服务被系统拦时退一步普通启动，实在不行播放本身不受影响
                runCatching { context.startService(intent) }
            }
    }

    /** 播一列歌，从 index 开始。 */
    fun playQueue(context: Context, songs: List<SongItem>, index: Int) {
        if (songs.isEmpty()) return
        runOnMain {
            init(context)
            ensureServiceStarted(context)
            val exo = ensurePlayer(context)
            queue = songs
            currentIndex = index.coerceIn(0, songs.lastIndex)
            positionMs = 0L
            durationMs = currentSong?.durationMs ?: 0L
            consecutiveErrors = 0
            lastError = null
            exo.setMediaItems(songs.map { mediaItemOf(it) }, currentIndex, 0L)
            exo.prepare()
            exo.play()
            isPlaying = true
            currentSong?.let { MusicStore.get(context).recordRecent(it.id) }
            saveQueueState()
        }
    }

    /** 下载完成的音乐 / 外部音频点开播：单独成队列直接播。 */
    fun playExternal(context: Context, uriString: String, title: String) {
        val song = SongItem(
            id = uriString,
            uriString = uriString,
            title = title.ifBlank { "音乐" }.substringBeforeLast('.').ifBlank { "音乐" },
            folderName = "Download",
            folderPath = "Download",
        )
        // 外部打开/下载的歌记进手动列表，音乐页能看到（系统音乐表不收 Download）
        runCatching { MusicStore.get(context).addManualSong(song) }
        playQueue(context, listOf(song), 0)
    }

    fun togglePlayPause(context: Context) {
        runOnMain {
            init(context)
            if (!hasQueue) return@runOnMain
            ensureServiceStarted(context)
            val exo = ensurePlayer(context)
            if (exo.isPlaying) {
                exo.pause()
            } else {
                if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(0L)
                exo.play()
            }
        }
    }

    fun pause() {
        runOnMain { player?.pause() }
    }

    fun next(context: Context) {
        runOnMain {
            init(context)
            val exo = ensurePlayer(context)
            if (exo.hasNextMediaItem()) {
                exo.seekToNextMediaItem()
                exo.play()
            } else if (loopMode == LoopMode.LIST && queue.isNotEmpty()) {
                exo.seekTo(0, 0L)
                exo.play()
            }
        }
    }

    fun previous(context: Context) {
        runOnMain {
            init(context)
            val exo = ensurePlayer(context)
            when {
                exo.currentPosition > 3_000 -> exo.seekTo(0L)
                exo.hasPreviousMediaItem() -> exo.seekToPreviousMediaItem()
                loopMode == LoopMode.LIST && queue.size > 1 ->
                    exo.seekTo(queue.lastIndex, 0L)
                else -> exo.seekTo(0L)
            }
            exo.play()
        }
    }

    fun seekTo(context: Context, positionMs: Long) {
        runOnMain {
            init(context)
            val exo = ensurePlayer(context)
            exo.seekTo(positionMs.coerceAtLeast(0L))
            this.positionMs = positionMs.coerceAtLeast(0L)
            saveQueueState()
        }
    }

    fun playQueueIndex(context: Context, index: Int) {
        runOnMain {
            init(context)
            if (index !in queue.indices) return@runOnMain
            ensureServiceStarted(context)
            val exo = ensurePlayer(context)
            exo.seekTo(index, 0L)
            exo.play()
        }
    }

    /** 下一首播放：插到当前歌后面。队列为空时直接播。 */
    fun playNext(context: Context, song: SongItem) {
        runOnMain {
            init(context)
            if (!hasQueue) {
                playQueue(context, listOf(song), 0)
                return@runOnMain
            }
            val exo = ensurePlayer(context)
            val insertAt = (currentIndex + 1).coerceAtMost(queue.size)
            queue = queue.toMutableList().also { it.add(insertAt, song) }
            exo.addMediaItem(insertAt, mediaItemOf(song))
            saveQueueState()
        }
    }

    fun addToQueueEnd(context: Context, song: SongItem) {
        runOnMain {
            init(context)
            if (!hasQueue) {
                playQueue(context, listOf(song), 0)
                return@runOnMain
            }
            val exo = ensurePlayer(context)
            queue = queue + song
            exo.addMediaItem(mediaItemOf(song))
            saveQueueState()
        }
    }

    fun removeFromQueue(context: Context, index: Int) {
        runOnMain {
            init(context)
            if (index !in queue.indices) return@runOnMain
            val exo = ensurePlayer(context)
            val wasCurrent = index == currentIndex
            queue = queue.toMutableList().also { it.removeAt(index) }
            exo.removeMediaItem(index)
            if (queue.isEmpty()) {
                currentIndex = -1
                isPlaying = false
                positionMs = 0L
                durationMs = 0L
                exo.stop()
                exo.clearMediaItems()
            } else {
                currentIndex = exo.currentMediaItemIndex.coerceIn(0, queue.lastIndex)
                if (wasCurrent) positionMs = exo.currentPosition.coerceAtLeast(0L)
            }
            saveQueueState()
        }
    }

    fun clearQueue(context: Context) {
        runOnMain {
            init(context)
            queue = emptyList()
            currentIndex = -1
            isPlaying = false
            positionMs = 0L
            durationMs = 0L
            player?.stop()
            player?.clearMediaItems()
            saveQueueState()
        }
    }

    /** 关闭播放条：停止播放、清队列、收通知。 */
    fun closePlayer(context: Context) {
        runOnMain {
            init(context)
            mainHandler.removeCallbacks(sleepRunnable)
            sleepDeadlineMs = 0L
            sleepAfterCurrent = false
            queue = emptyList()
            currentIndex = -1
            isPlaying = false
            positionMs = 0L
            durationMs = 0L
            runCatching { player?.stop() }
            runCatching { player?.clearMediaItems() }
            saveQueueState()
            runCatching {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, MusicService::class.java)
                )
            }
        }
    }

    fun setShuffle(context: Context, value: Boolean) {
        runOnMain {
            init(context)
            shuffle = value
            MusicPrefs.prefs(context).edit().putBoolean(MusicPrefs.KEY_SHUFFLE, value).apply()
            player?.shuffleModeEnabled = value
        }
    }

    fun setLoopMode(context: Context, mode: LoopMode) {
        runOnMain {
            init(context)
            loopMode = mode
            MusicPrefs.prefs(context).edit().putString(MusicPrefs.KEY_LOOP, mode.name).apply()
            player?.repeatMode = repeatModeOf(mode)
        }
    }

    fun cycleLoopMode(context: Context) {
        val next = when (loopMode) {
            LoopMode.OFF -> LoopMode.LIST
            LoopMode.LIST -> LoopMode.SINGLE
            LoopMode.SINGLE -> LoopMode.OFF
        }
        setLoopMode(context, next)
    }

    /** 定时关闭：minutes<=0 取消，最多 600 分钟；afterCurrent=true 表示播完这首停。 */
    fun setSleepTimer(minutes: Int, afterCurrent: Boolean = false) {
        val clampedMinutes = minutes.coerceAtMost(CUSTOM_SLEEP_MAX_MINUTES)
        runOnMain {
            mainHandler.removeCallbacks(sleepRunnable)
            sleepAfterCurrent = afterCurrent
            sleepDeadlineMs = if (clampedMinutes > 0 && !afterCurrent) {
                sleepDeadline(clampedMinutes, System.currentTimeMillis())
            } else 0L
            if (sleepDeadlineMs > 0) {
                mainHandler.postDelayed(
                    sleepRunnable,
                    (sleepDeadlineMs - System.currentTimeMillis()).coerceAtLeast(0L),
                )
            }
        }
    }

    fun clearError() {
        lastError = null
    }

    // ---- 记住上次队列 ----

    private fun rememberQueueEnabled(): Boolean {
        val ctx = appContext ?: return true
        return MusicPrefs.prefs(ctx).getBoolean(MusicPrefs.KEY_REMEMBER_QUEUE, true)
    }

    private fun saveQueueState() {
        val ctx = appContext ?: return
        val editor = MusicPrefs.prefs(ctx).edit()
        if (!rememberQueueEnabled() || queue.isEmpty()) {
            editor.remove(MusicPrefs.KEY_QUEUE)
                .remove(MusicPrefs.KEY_QUEUE_INDEX)
                .remove(MusicPrefs.KEY_QUEUE_POSITION)
                .apply()
            return
        }
        val arr = JSONArray()
        queue.forEach { arr.put(songToJson(it)) }
        editor.putString(MusicPrefs.KEY_QUEUE, arr.toString())
            .putInt(MusicPrefs.KEY_QUEUE_INDEX, currentIndex)
            .putLong(
                MusicPrefs.KEY_QUEUE_POSITION,
                player?.currentPosition?.coerceAtLeast(0L) ?: positionMs,
            )
            .apply()
    }

    /**
     * 打开音乐页时恢复上次队列（暂停状态，不自动出声、不起服务）。
     * 已经有队列时什么都不做。
     */
    fun restoreQueueIfNeeded(context: Context) {
        runOnMain {
            init(context)
            if (queue.isNotEmpty()) return@runOnMain
            if (!rememberQueueEnabled()) return@runOnMain
            val prefs = MusicPrefs.prefs(context)
            val saved = prefs.getString(MusicPrefs.KEY_QUEUE, null) ?: return@runOnMain
            val songs = runCatching {
                val arr = JSONArray(saved)
                List(arr.length()) { songFromJson(arr.getJSONObject(it)) }
                    .filter { it.uriString.isNotBlank() }
            }.getOrDefault(emptyList())
            if (songs.isEmpty()) return@runOnMain
            queue = songs
            currentIndex = prefs.getInt(MusicPrefs.KEY_QUEUE_INDEX, 0)
                .coerceIn(0, songs.lastIndex)
            positionMs = prefs.getLong(MusicPrefs.KEY_QUEUE_POSITION, 0L).coerceAtLeast(0L)
            durationMs = currentSong?.durationMs ?: 0L
            isPlaying = false
            // 播放器装好队列待命，按播放就能接着听
            ensurePlayer(context)
        }
    }

    /** 服务销毁时释放播放器；队列状态保留，界面按播放会重建。 */
    internal fun onServiceDestroyed() {
        runOnMain {
            tickerRunning = false
            mainHandler.removeCallbacks(ticker)
            runCatching { player?.release() }
            player = null
            EqualizerController.detach()
            isPlaying = false
        }
    }
}

// ---- 后台播放服务：通知栏 / 锁屏控制 ----

class MusicService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        // startForegroundService 拉起后系统只给约 5 秒：先立刻上前台通知，
        // 免得暂停状态点控件时 Media3 还没发通知就超时闪退。Media3 随后会更新它。
        runCatching {
            val channelId = "music_playback"
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                val nm = getSystemService(android.app.NotificationManager::class.java)
                if (nm.getNotificationChannel(channelId) == null) {
                    nm.createNotificationChannel(
                        android.app.NotificationChannel(
                            channelId, "音乐播放",
                            android.app.NotificationManager.IMPORTANCE_LOW,
                        )
                    )
                }
            }
            val notification = androidx.core.app.NotificationCompat.Builder(this, channelId)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("随播音乐")
                .setOngoing(true)
                .build()
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    4201, notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(4201, notification)
            }
        }
        val player = MusicEngine.ensurePlayer(this)
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity)
            .build()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider(this).apply {
                setSmallIcon(R.mipmap.ic_launcher)
            }
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            // 没在放就收工；正在放则继续后台播放（通知栏还在）
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.release()
        mediaSession = null
        MusicEngine.onServiceDestroyed()
        super.onDestroy()
    }
}
