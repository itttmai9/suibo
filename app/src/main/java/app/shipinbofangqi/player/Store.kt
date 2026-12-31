package app.shipinbofangqi.player

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

data class Settings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val colorChoice: ColorChoice = ColorChoice.BLUE,
    val defaultSpeed: Float = 1.0f,
    val autoNext: Boolean = true,
    val rememberProgress: Boolean = true,
    val gesturesEnabled: Boolean = true,
    val doubleTapStepSec: Int = 10,
    val defaultMute: Boolean = false,
    val lastMuted: Boolean = false,
    val subtitleEnabled: Boolean = true,
    val subtitleFontSp: Int = 18,
    val specifiedFolderUri: String = "",
    val specifiedFolderName: String = "",
    val appLockEnabled: Boolean = false,
    val coverMode: CoverMode = CoverMode.BLUR,
    val hideRecents: Boolean = true,
    val sortMode: SortMode = SortMode.TIME,
    val orientationMode: OrientationMode = OrientationMode.AUTO,
    val uiScale: Float = 1.0f,
    // ---- v1.2.0 新增 ----
    val decoderChoice: DecoderChoice = DecoderChoice.AUTO,
    val audioDelayMs: Int = 0,
    val subtitleDelayMs: Int = 0,
    val subtitleColorArgb: Long = 0xFFFFFFFFL,
    val subtitleOutline: Boolean = true,
    val subtitleBackground: Boolean = false,
    val subtitleBottomPct: Int = 8,
    val volumeBoostPct: Int = 100,
    val showClockBattery: Boolean = false,
    val pipEnabled: Boolean = false,
    val bgAudioEnabled: Boolean = false,
    val screenshotEnabled: Boolean = false,
    val rememberPerVideo: Boolean = true,
    val filterBrightness: Int = 0,
    val filterContrast: Int = 0,
    val filterSaturation: Int = 0,
    val gridView: Boolean = false,
    val newVideoNotify: Boolean = false,
    val browserTextZoom: Int = 100,
    // ---- v1.3.0 新增 ----
    val gestureSensitivity: Float = 1.0f,
    val longPressSpeed: Float = 2.0f,
)

/**
 * 所有持久化状态：设置、收藏、播放进度（兼最近播放）。
 * 用 SharedPreferences + JSON，数据量小，足够用。
 * 状态用 Compose mutableState 暴露，改动自动刷新界面并落盘。
 */
class Store(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("video_player", Context.MODE_PRIVATE)

    var settings by mutableStateOf(loadSettings())
        private set

    var favorites by mutableStateOf(loadFavorites())
        private set

    var progress by mutableStateOf(loadProgress())
        private set

    fun updateSettings(transform: (Settings) -> Settings) {
        val next = transform(settings)
        if (next == settings) return
        settings = next
        saveSettings(next)
    }

    fun isFavorite(id: String): Boolean = favorites.containsKey(id)

    fun toggleFavorite(item: VideoItem) {
        val next = favorites.toMutableMap()
        if (next.containsKey(item.id)) next.remove(item.id) else next[item.id] = item
        favorites = next
        saveFavorites(next)
    }

    /** 记录进度；看完了就删掉记录（最近里不再显示、也不续播）。 */
    fun saveProgress(item: VideoItem, positionMs: Long, durationMs: Long) {
        if (!settings.rememberProgress) return
        val next = progress.toMutableMap()
        if (isFinished(positionMs, durationMs) || positionMs <= 1_000) {
            if (next.remove(item.id) == null) return
        } else {
            next[item.id] = ProgressRecord(
                item = item,
                positionMs = positionMs,
                durationMs = if (durationMs > 0) durationMs else item.durationMs,
                lastPlayedAt = System.currentTimeMillis(),
            )
        }
        // 最近最多留 200 条，避免无限膨胀
        val trimmed = if (next.size > 200) {
            next.entries.sortedByDescending { it.value.lastPlayedAt }
                .take(200).associate { it.key to it.value }
        } else next
        progress = trimmed
        saveProgressMap(trimmed)
    }

    /** 视频被删/移入隐私空间后，清掉收藏和最近里的残留。 */
    fun removeVideoRecords(ids: Set<String>) {
        if (ids.isEmpty()) return
        val nextFav = favorites.filterKeys { it !in ids }
        if (nextFav.size != favorites.size) {
            favorites = nextFav
            saveFavorites(nextFav)
        }
        val nextProg = progress.filterKeys { it !in ids }
        if (nextProg.size != progress.size) {
            progress = nextProg
            saveProgressMap(nextProg)
        }
    }

    /** 不扫描隐藏的文件夹路径集合（文件管理增强）。 */
    var hiddenFolders by mutableStateOf(loadHiddenFolders())
        private set

    fun setFolderHidden(path: String, hidden: Boolean) {
        val next = if (hidden) hiddenFolders + path else hiddenFolders - path
        if (next == hiddenFolders) return
        hiddenFolders = next
        prefs.edit().putStringSet(KEY_HIDDEN_FOLDERS, next).apply()
    }

    private fun loadHiddenFolders(): Set<String> =
        prefs.getStringSet(KEY_HIDDEN_FOLDERS, emptySet())?.toSet() ?: emptySet()

    fun clearRecent() {
        progress = emptyMap()
        prefs.edit().remove(KEY_PROGRESS).apply()
    }

    fun recentList(): List<ProgressRecord> =
        progress.values.sortedByDescending { it.lastPlayedAt }

    // ---- 设置存取 ----

    private fun loadSettings(): Settings {
        val s = prefs.getString(KEY_SETTINGS, null) ?: return Settings()
        return runCatching {
            val o = JSONObject(s)
            Settings(
                themeMode = enumOr(o.optString("themeMode"), ThemeMode.SYSTEM),
                colorChoice = enumOr(o.optString("colorChoice"), ColorChoice.BLUE),
                defaultSpeed = clampSpeed(o.optDouble("defaultSpeed", 1.0).toFloat()),
                autoNext = o.optBoolean("autoNext", true),
                rememberProgress = o.optBoolean("rememberProgress", true),
                gesturesEnabled = o.optBoolean("gesturesEnabled", true),
                doubleTapStepSec = o.optInt("doubleTapStepSec", 10),
                defaultMute = o.optBoolean("defaultMute", false),
                lastMuted = o.optBoolean("lastMuted", false),
                subtitleEnabled = o.optBoolean("subtitleEnabled", true),
                subtitleFontSp = o.optInt("subtitleFontSp", 18).coerceIn(12, 30),
                specifiedFolderUri = o.optString("specifiedFolderUri", ""),
                specifiedFolderName = o.optString("specifiedFolderName", ""),
                appLockEnabled = o.optBoolean("appLockEnabled", false),
                coverMode = enumOr(o.optString("coverMode"), CoverMode.BLUR),
                hideRecents = o.optBoolean("hideRecents", true),
                sortMode = enumOr(o.optString("sortMode"), SortMode.TIME),
                orientationMode = enumOr(o.optString("orientationMode"), OrientationMode.AUTO),
                uiScale = o.optDouble("uiScale", 1.0).toFloat().coerceIn(0.8f, 1.3f),
                decoderChoice = enumOr(o.optString("decoderChoice"), DecoderChoice.AUTO),
                audioDelayMs = o.optInt("audioDelayMs", 0).coerceIn(-5000, 5000),
                subtitleDelayMs = o.optInt("subtitleDelayMs", 0).coerceIn(-10000, 10000),
                subtitleColorArgb = o.optLong("subtitleColorArgb", 0xFFFFFFFFL),
                subtitleOutline = o.optBoolean("subtitleOutline", true),
                subtitleBackground = o.optBoolean("subtitleBackground", false),
                subtitleBottomPct = o.optInt("subtitleBottomPct", 8).coerceIn(0, 40),
                volumeBoostPct = o.optInt("volumeBoostPct", 100).coerceIn(100, 200),
                showClockBattery = o.optBoolean("showClockBattery", false),
                pipEnabled = o.optBoolean("pipEnabled", false),
                bgAudioEnabled = o.optBoolean("bgAudioEnabled", false),
                screenshotEnabled = o.optBoolean("screenshotEnabled", false),
                rememberPerVideo = o.optBoolean("rememberPerVideo", true),
                filterBrightness = o.optInt("filterBrightness", 0).coerceIn(-50, 50),
                filterContrast = o.optInt("filterContrast", 0).coerceIn(-50, 50),
                filterSaturation = o.optInt("filterSaturation", 0).coerceIn(-100, 100),
                gridView = o.optBoolean("gridView", false),
                newVideoNotify = o.optBoolean("newVideoNotify", false),
                browserTextZoom = o.optInt("browserTextZoom", 100).coerceIn(50, 200),
                gestureSensitivity = o.optDouble("gestureSensitivity", 1.0).toFloat().coerceIn(0.5f, 2.0f),
                longPressSpeed = clampSpeed(o.optDouble("longPressSpeed", 2.0).toFloat()),
            )
        }.getOrDefault(Settings())
    }

    private fun saveSettings(s: Settings) {
        val o = JSONObject().apply {
            put("themeMode", s.themeMode.name)
            put("colorChoice", s.colorChoice.name)
            put("defaultSpeed", s.defaultSpeed.toDouble())
            put("autoNext", s.autoNext)
            put("rememberProgress", s.rememberProgress)
            put("gesturesEnabled", s.gesturesEnabled)
            put("doubleTapStepSec", s.doubleTapStepSec)
            put("defaultMute", s.defaultMute)
            put("lastMuted", s.lastMuted)
            put("subtitleEnabled", s.subtitleEnabled)
            put("subtitleFontSp", s.subtitleFontSp)
            put("specifiedFolderUri", s.specifiedFolderUri)
            put("specifiedFolderName", s.specifiedFolderName)
            put("appLockEnabled", s.appLockEnabled)
            put("coverMode", s.coverMode.name)
            put("hideRecents", s.hideRecents)
            put("sortMode", s.sortMode.name)
            put("orientationMode", s.orientationMode.name)
            put("uiScale", s.uiScale.toDouble())
            put("decoderChoice", s.decoderChoice.name)
            put("audioDelayMs", s.audioDelayMs)
            put("subtitleDelayMs", s.subtitleDelayMs)
            put("subtitleColorArgb", s.subtitleColorArgb)
            put("subtitleOutline", s.subtitleOutline)
            put("subtitleBackground", s.subtitleBackground)
            put("subtitleBottomPct", s.subtitleBottomPct)
            put("volumeBoostPct", s.volumeBoostPct)
            put("showClockBattery", s.showClockBattery)
            put("pipEnabled", s.pipEnabled)
            put("bgAudioEnabled", s.bgAudioEnabled)
            put("screenshotEnabled", s.screenshotEnabled)
            put("rememberPerVideo", s.rememberPerVideo)
            put("filterBrightness", s.filterBrightness)
            put("filterContrast", s.filterContrast)
            put("filterSaturation", s.filterSaturation)
            put("gridView", s.gridView)
            put("newVideoNotify", s.newVideoNotify)
            put("browserTextZoom", s.browserTextZoom)
            put("gestureSensitivity", s.gestureSensitivity.toDouble())
            put("longPressSpeed", s.longPressSpeed.toDouble())
        }
        prefs.edit().putString(KEY_SETTINGS, o.toString()).apply()
    }

    // ---- 收藏 / 进度存取 ----

    private fun loadFavorites(): Map<String, VideoItem> {
        val s = prefs.getString(KEY_FAVORITES, null) ?: return emptyMap()
        return runCatching {
            val arr = JSONArray(s)
            buildMap {
                for (i in 0 until arr.length()) {
                    val item = itemFromJson(arr.getJSONObject(i))
                    put(item.id, item)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun saveFavorites(map: Map<String, VideoItem>) {
        val arr = JSONArray()
        map.values.forEach { arr.put(itemToJson(it)) }
        prefs.edit().putString(KEY_FAVORITES, arr.toString()).apply()
    }

    private fun loadProgress(): Map<String, ProgressRecord> {
        val s = prefs.getString(KEY_PROGRESS, null) ?: return emptyMap()
        return runCatching {
            val arr = JSONArray(s)
            buildMap {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val item = itemFromJson(o.getJSONObject("item"))
                    put(
                        item.id,
                        ProgressRecord(
                            item = item,
                            positionMs = o.optLong("positionMs"),
                            durationMs = o.optLong("durationMs"),
                            lastPlayedAt = o.optLong("lastPlayedAt"),
                        )
                    )
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun saveProgressMap(map: Map<String, ProgressRecord>) {
        val arr = JSONArray()
        map.values.forEach { r ->
            arr.put(JSONObject().apply {
                put("item", itemToJson(r.item))
                put("positionMs", r.positionMs)
                put("durationMs", r.durationMs)
                put("lastPlayedAt", r.lastPlayedAt)
            })
        }
        prefs.edit().putString(KEY_PROGRESS, arr.toString()).apply()
    }


    // ---- v1.3.0：每视频解码阶段记忆（秒播）----
    // 值是 DecoderStage 名字；只记成功播起来的阶段，下次直接用，不再试错等待。
    private var decodeStageCache: MutableMap<String, String>? = null

    fun rememberedDecodeStage(videoId: String): String? {
        val map = decodeStageCache ?: loadStringMap(KEY_DECODE_STAGES).also { decodeStageCache = it }
        return map[videoId]
    }

    fun rememberDecodeStage(videoId: String, stageName: String) {
        if (videoId.isBlank() || stageName.isBlank()) return
        val map = decodeStageCache ?: loadStringMap(KEY_DECODE_STAGES).also { decodeStageCache = it }
        if (map[videoId] == stageName) return
        map[videoId] = stageName
        // 最多留 500 条，防无限膨胀（简单截断，旧的先丢）
        while (map.size > 500) map.remove(map.keys.first())
        saveStringMap(KEY_DECODE_STAGES, map)
    }

    // ---- v1.3.0：继续观看里手动移除的条目（按 lastPlayedAt 区分，重新看过会再出现）----
    var continueDismissed by mutableStateOf(loadStringMap(KEY_CONTINUE_DISMISSED))
        private set

    fun dismissContinue(videoId: String, lastPlayedAt: Long) {
        val next = continueDismissed.toMutableMap()
        next[videoId] = lastPlayedAt.toString()
        continueDismissed = next
        saveStringMap(KEY_CONTINUE_DISMISSED, next)
    }

    private fun loadStringMap(key: String): MutableMap<String, String> {
        val s = prefs.getString(key, null) ?: return mutableMapOf()
        return runCatching {
            val o = JSONObject(s)
            mutableMapOf<String, String>().apply {
                o.keys().forEach { k -> put(k, o.optString(k)) }
            }
        }.getOrDefault(mutableMapOf())
    }

    private fun saveStringMap(key: String, map: Map<String, String>) {
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, v) }
        prefs.edit().putString(key, o.toString()).apply()
    }

    companion object {
        private const val KEY_SETTINGS = "settings"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_PROGRESS = "progress"
        private const val KEY_HIDDEN_FOLDERS = "hidden_folders"
        private const val KEY_DECODE_STAGES = "decode_stages"
        private const val KEY_CONTINUE_DISMISSED = "continue_dismissed"
    }
}

private inline fun <reified T : Enum<T>> enumOr(name: String, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: fallback

fun itemToJson(item: VideoItem): JSONObject = JSONObject().apply {
    put("id", item.id)
    put("uri", item.uriString)
    put("title", item.title)
    put("folderName", item.folderName)
    put("folderPath", item.folderPath)
    put("durationMs", item.durationMs)
    put("sizeBytes", item.sizeBytes)
    put("width", item.width)
    put("height", item.height)
    put("dateAddedSec", item.dateAddedSec)
    put("mimeType", item.mimeType)
    put("filePath", item.filePath)
}

fun itemFromJson(o: JSONObject): VideoItem = VideoItem(
    id = o.optString("id"),
    uriString = o.optString("uri"),
    title = o.optString("title"),
    folderName = o.optString("folderName"),
    folderPath = o.optString("folderPath"),
    durationMs = o.optLong("durationMs"),
    sizeBytes = o.optLong("sizeBytes"),
    width = o.optInt("width"),
    height = o.optInt("height"),
    dateAddedSec = o.optLong("dateAddedSec"),
    mimeType = o.optString("mimeType"),
    filePath = o.optString("filePath"),
)
