package app.shipinbofangqi.player

import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 内置浏览器（v1.2.0 按正经浏览器标准重做）：
 * 顶栏后退/前进 + 地址栏（网址/搜索合一、书签/历史/搜索引擎联想、
 * https 安全锁、刷新/停止、加载进度）；底栏主页/书签/嗅探（带数量）/
 * 标签（蓝徽标）/菜单（书签、历史、下载、页内查找、电脑版、无痕、
 * 页面缩放、分享、复制、收藏、设置）。
 * 多标签 WebView 存在 BrowserSession 里切换不丢，普通标签的网址
 * 持久化、重启后恢复；书签可改标题/长按管理，历史按时间分组可搜索；
 * 页内查找高亮+计数，文字缩放和手势缩放真生效，电脑版即时切换；
 * 广告域名拦截 + 自动弹窗拦截（用户点开的新窗口开新标签）；
 * 网页触发下载先弹确认（可选存入隐私空间），嗅探保留类型/大小档位/
 * 自定义范围/搜索/排序，一键只下筛选结果；油猴脚本注入和
 * videodl:// 转任务保留（Scripts.kt）。
 *
 * 无痕的限度（如实说明）：Android WebView 所有标签共用一个 CookieManager，
 * 没法给无痕标签单独隔离 cookie。所以无痕做到的是：不记历史、不存标签、
 * 不写缓存（LOAD_NO_CACHE）、关 DOM 存储、不收第三方 cookie、
 * 关掉标签时清缓存和 session cookie。代价是清 session cookie 会让
 * 普通标签里靠 session cookie 登录的网站也退出登录；无痕期间网站
 * 仍可能读到之前普通模式存下的持久 cookie。
 */

private const val BROWSER_PREFS = "browser"
private const val DESKTOP_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/126.0.0.0 Safari/537.36"

data class BrowserBookmark(val title: String, val url: String)
data class BrowserHistoryEntry(val title: String, val url: String, val timeMs: Long)

internal class BrowserTabState(val incognito: Boolean) {
    val id: String = UUID.randomUUID().toString()
    val gmToken: String = UUID.randomUUID().toString() + UUID.randomUUID().toString()
    var title by mutableStateOf(if (incognito) "无痕标签" else "新标签")
    var url by mutableStateOf("")
    var progress by mutableIntStateOf(0)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var desktop by mutableStateOf(false)
    /** 打不开网页时的整页错误（断网/SSL 等），null 表示没错。 */
    var error by mutableStateOf<String?>(null)
    /** 服务器返回 404 等时的横幅提示（页面本身照常显示），null 表示没错。 */
    var httpError by mutableStateOf<String?>(null)
    /** 页内查找：当前第几处（从 0 数）/ 共几处。 */
    var findActive by mutableIntStateOf(0)
    var findTotal by mutableIntStateOf(0)
    val sniffItems: SnapshotStateList<SniffItem> = mutableStateListOf()
    var webView: WebView? = null
    var contextWrapper: MutableContextWrapper? = null
    var bridge: GmBridge? = null
    var pendingUrl: String = ""
    var sniffPageUrl: String = ""
    val injectedScripts: MutableSet<String> = mutableSetOf()
    var delayedScan: Runnable? = null
    val isLoading: Boolean get() = progress in 1..99
}

internal class BrowserJsDialog(
    val type: String, // alert / confirm / prompt
    val message: String,
    val defaultValue: String,
    val result: JsResult?,
    val promptResult: JsPromptResult?,
)

internal class BrowserLongPress(val url: String, val isImage: Boolean)

/** 网页触发的下载，等用户确认后才转成下载任务。 */
internal class BrowserPendingDownload(
    val task: DownloadTask,
    val fileName: String,
    val host: String,
    val sizeBytes: Long,
)

internal object BrowserSession {
    val tabs: SnapshotStateList<BrowserTabState> = mutableStateListOf()
    var activeId by mutableStateOf<String?>(null)
    val bookmarks: SnapshotStateList<BrowserBookmark> = mutableStateListOf()
    val history: SnapshotStateList<BrowserHistoryEntry> = mutableStateListOf()
    var engine by mutableStateOf(BrowserSearchEngine.BAIDU)
    var adBlock by mutableStateOf(true)
    // 嗅探筛选里记住的选择（自定义大小、大小档位、排序方向）
    var sniffSizePreset by mutableStateOf(SniffSizePreset.ALL)
    var sniffCustomMinMb by mutableStateOf("")
    var sniffCustomMaxMb by mutableStateOf("")
    var sniffSortDescending by mutableStateOf(true)
    var desktopDefault by mutableStateOf(false)
    /** 页面文字缩放（百分比）。和 Store.settings.browserTextZoom 双向同步，
     *  BrowserTab 负责对齐；这里是浏览器实际用的那份。 */
    var textZoom by mutableIntStateOf(100)
    /** textZoom 是不是从浏览器自己的存档里读出来的（区分"没设过"）。 */
    var textZoomFromPrefs: Boolean = false
        private set
    /** 手势缩放（双指放大页面）开关。 */
    var gestureZoom by mutableStateOf(true)
    var fullscreenView by mutableStateOf<View?>(null)
    var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    var jsDialog by mutableStateOf<BrowserJsDialog?>(null)
    var longPress by mutableStateOf<BrowserLongPress?>(null)
    var pendingDownload by mutableStateOf<BrowserPendingDownload?>(null)
    var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    var fileChooserRequest by mutableIntStateOf(0)
    var fileChooserMimes: Array<String> = arrayOf("*/*")
    var addTasks: ((List<DownloadTask>) -> Unit)? = null
    var appContext: Context? = null
    private var loaded = false

    fun activeTab(): BrowserTabState? =
        tabs.firstOrNull { it.id == activeId } ?: tabs.firstOrNull()

    fun ensureLoaded(context: Context) {
        appContext = context.applicationContext
        if (loaded) return
        loaded = true
        val prefs = context.applicationContext
            .getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE)
        engine = BrowserSearchEngine.fromKey(prefs.getString("engine", null))
        adBlock = prefs.getBoolean("ad_block", true)
        sniffSizePreset = SniffSizePreset.fromKey(prefs.getString("sniff_size_preset", null))
        sniffCustomMinMb = prefs.getString("sniff_custom_min_mb", "") ?: ""
        sniffCustomMaxMb = prefs.getString("sniff_custom_max_mb", "") ?: ""
        sniffSortDescending = prefs.getBoolean("sniff_sort_descending", true)
        desktopDefault = prefs.getBoolean("desktop_default", false)
        gestureZoom = prefs.getBoolean("gesture_zoom", true)
        if (prefs.contains("text_zoom")) {
            textZoom = clampBrowserTextZoom(prefs.getInt("text_zoom", 100))
            textZoomFromPrefs = true
        }
        val bookmarkJson = prefs.getString("bookmarks", null)
        if (bookmarkJson != null) {
            runCatching {
                val arr = JSONArray(bookmarkJson)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    bookmarks += BrowserBookmark(o.optString("title"), o.optString("url"))
                }
            }
        }
        // 书签只放用户自己收藏的，不再默认塞百度/Bing/Google 三个。
        // 老版本已经塞进去的那三个，一次性清掉（只清这一次，之后用户
        // 自己再收藏它们不会被删）；起始页只单独显示当前选的搜索引擎。
        if (!prefs.getBoolean("bookmarks_defaults_cleaned_v1", false)) {
            val cleaned = withoutDefaultSearchBookmarks(bookmarks)
            if (cleaned.size != bookmarks.size) {
                bookmarks.clear()
                bookmarks += cleaned
            }
            prefs.edit().putBoolean("bookmarks_defaults_cleaned_v1", true).apply()
            saveBookmarks()
        }
        runCatching {
            val arr = JSONArray(prefs.getString("history", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                history += BrowserHistoryEntry(
                    o.optString("title"), o.optString("url"), o.optLong("time"),
                )
            }
        }
        // 恢复上次的普通标签（只恢复网址列表，页面在切到那个标签时才加载；
        // 无痕标签从不保存）。恢复了标签就不再自动打开搜索引擎主页。
        if (tabs.isEmpty()) {
            val saved = decodeSavedBrowserTabs(prefs.getString("saved_tabs", null))
            for (savedTab in saved) {
                val tab = BrowserTabState(incognito = false)
                tab.title = savedTab.title.ifBlank { "新标签" }
                tab.url = savedTab.url
                tab.pendingUrl = savedTab.url
                tab.desktop = savedTab.desktop
                tabs += tab
            }
            if (tabs.isNotEmpty()) {
                val savedActive = prefs.getInt("saved_active", 0)
                activeId = tabs[savedActive.coerceIn(0, tabs.lastIndex)].id
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
    }

    private fun prefs() = appContext?.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE)

    fun saveSettings() {
        prefs()?.edit()
            ?.putString("engine", engine.key)
            ?.putBoolean("ad_block", adBlock)
            ?.putBoolean("desktop_default", desktopDefault)
            ?.putBoolean("gesture_zoom", gestureZoom)
            ?.putInt("text_zoom", textZoom)
            ?.apply()
    }

    /** 改文字缩放：存下来并马上应用到所有已打开的标签。 */
    fun updateTextZoom(zoom: Int) {
        val next = clampBrowserTextZoom(zoom)
        textZoom = next
        textZoomFromPrefs = true
        saveSettings()
        tabs.forEach { tab ->
            runCatching { tab.webView?.settings?.textZoom = next }
        }
    }

    /** 改手势缩放开关：存下来并马上应用到所有已打开的标签。 */
    fun updateGestureZoom(on: Boolean) {
        gestureZoom = on
        saveSettings()
        tabs.forEach { tab -> tab.webView?.let { applyZoomSettings(it) } }
    }

    fun saveSniffFilterPrefs(
        preset: SniffSizePreset,
        customMinMb: String,
        customMaxMb: String,
        sortDescending: Boolean,
    ) {
        sniffSizePreset = preset
        sniffCustomMinMb = customMinMb
        sniffCustomMaxMb = customMaxMb
        sniffSortDescending = sortDescending
        prefs()?.edit()
            ?.putString("sniff_size_preset", preset.key)
            ?.putString("sniff_custom_min_mb", customMinMb)
            ?.putString("sniff_custom_max_mb", customMaxMb)
            ?.putBoolean("sniff_sort_descending", sortDescending)
            ?.apply()
    }

    fun saveBookmarks() {
        val arr = JSONArray()
        bookmarks.forEach {
            arr.put(JSONObject().put("title", it.title).put("url", it.url))
        }
        prefs()?.edit()?.putString("bookmarks", arr.toString())?.apply()
    }

    fun saveHistory() {
        val arr = JSONArray()
        history.take(300).forEach {
            arr.put(
                JSONObject().put("title", it.title).put("url", it.url)
                    .put("time", it.timeMs)
            )
        }
        prefs()?.edit()?.putString("history", arr.toString())?.apply()
    }

    fun recordHistory(title: String, url: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val existing = history.firstOrNull { it.url == url }
        if (existing != null && existing.title == title &&
            history.firstOrNull()?.url == url
        ) return
        history.removeAll { it.url == url }
        history.add(
            0,
            BrowserHistoryEntry(
                title = title.ifBlank { existing?.title ?: sniffUrlHost(url) },
                url = url,
                timeMs = System.currentTimeMillis(),
            ),
        )
        while (history.size > 300) history.removeAt(history.lastIndex)
        saveHistory()
    }

    /** 把当前普通标签的网址存下来，下次打开浏览器恢复。无痕标签不存。 */
    fun saveTabs() {
        val normal = tabs.filter {
            !it.incognito &&
                (it.url.startsWith("http://") || it.url.startsWith("https://"))
        }
        val saved = normal.map { SavedBrowserTab(it.url, it.title, it.desktop) }
        val activeIndex = normal.indexOfFirst { it.id == activeId }
            .coerceAtLeast(0)
        prefs()?.edit()
            ?.putString("saved_tabs", encodeSavedBrowserTabs(saved))
            ?.putInt("saved_active", activeIndex)
            ?.apply()
    }

    fun activate(tab: BrowserTabState) {
        activeId = tab.id
        saveTabs()
    }

    fun newTab(incognito: Boolean = false, url: String = "", activate: Boolean = true): BrowserTabState {
        val tab = BrowserTabState(incognito)
        tab.desktop = desktopDefault
        // 没指定网址的新标签：普通标签直接打开设置里选的搜索引擎主页
        // （选了 Bing 就打开 Bing）；无痕标签保持空白起始页，不自动打开
        // 任何网页，起始页上只放当前搜索引擎一个入口，点开才去。
        // 已有标签（恢复的旧标签）不走这里，页面保持原样不被换掉。
        val target = url.ifBlank { browserDefaultNewTabUrl(engine, incognito) }
        tab.pendingUrl = target
        tab.url = target
        tabs += tab
        if (activate) activeId = tab.id
        saveTabs()
        return tab
    }

    fun closeTab(tab: BrowserTabState) {
        jsDialog?.let { dialog ->
            jsDialog = null
            runCatching { dialog.result?.cancel() }
            runCatching { dialog.promptResult?.cancel() }
        }
        if (activeId == tab.id && fullscreenView != null) {
            fullscreenView = null
            runCatching { fullscreenCallback?.onCustomViewHidden() }
            fullscreenCallback = null
        }
        val index = tabs.indexOf(tab)
        destroyTabWebView(tab)
        tabs.remove(tab)
        if (tab.incognito) {
            // 清 session cookie（限度见文件头注释）
            runCatching {
                CookieManager.getInstance().removeSessionCookies(null)
                CookieManager.getInstance().flush()
            }
        }
        if (tabs.isEmpty()) {
            newTab()
        } else if (activeId == tab.id) {
            activeId = tabs[index.coerceAtMost(tabs.lastIndex)].id
        }
        saveTabs()
    }

    /** 关闭全部标签，留一个全新的（进所选搜索引擎）。 */
    fun closeAllTabs() {
        val hadIncognito = tabs.any { it.incognito }
        tabs.toList().forEach { destroyTabWebView(it) }
        tabs.clear()
        activeId = null
        if (hadIncognito) {
            runCatching {
                CookieManager.getInstance().removeSessionCookies(null)
                CookieManager.getInstance().flush()
            }
        }
        newTab()
    }

    private fun destroyTabWebView(tab: BrowserTabState) {
        tab.delayedScan?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        tab.delayedScan = null
        val webView = tab.webView ?: return
        tab.webView = null
        tab.bridge = null
        runCatching {
            webView.stopLoading()
            if (tab.incognito) webView.clearCache(true)
            webView.removeJavascriptInterface("__SuiboGM")
            webView.webChromeClient = null
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.removeAllViews()
            webView.destroy()
        }
    }
}

// ---- 本模块自画图标（AppIcons 里没有的：主页/前进/分享/复制/电脑/查找/字号）----

private object BrowserIcons {
    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathFillType = PathFillType.NonZero,
            ) { block() }
        }.build()

    val Home = icon("browserHome") {
        moveTo(4f, 11f); lineTo(12f, 4f); lineTo(20f, 11f)
        moveTo(6f, 9.5f); verticalLineTo(19f)
        arcTo(1.5f, 1.5f, 0f, false, false, 7.5f, 20.5f)
        horizontalLineTo(16.5f)
        arcTo(1.5f, 1.5f, 0f, false, false, 18f, 19f)
        verticalLineTo(9.5f)
        moveTo(10f, 20.5f); verticalLineTo(14.5f)
        arcTo(2f, 2f, 0f, false, true, 14f, 14.5f)
        horizontalLineTo(10f); verticalLineTo(20.5f)
    }
    val ArrowForward = icon("browserForward") {
        moveTo(4f, 12f); horizontalLineTo(19f)
        moveTo(13f, 5.5f); lineTo(19.5f, 12f); lineTo(13f, 18.5f)
    }
    val Share = icon("browserShare") {
        moveTo(12f, 3.5f); verticalLineTo(15f)
        moveTo(7.5f, 7.5f); lineTo(12f, 3f); lineTo(16.5f, 7.5f)
        moveTo(5f, 12f); verticalLineTo(19f)
        arcTo(1.5f, 1.5f, 0f, false, false, 6.5f, 20.5f)
        horizontalLineTo(17.5f)
        arcTo(1.5f, 1.5f, 0f, false, false, 19f, 19f)
        verticalLineTo(12f)
    }
    val Copy = icon("browserCopy") {
        moveTo(9f, 9f); horizontalLineTo(19f); verticalLineTo(19f)
        arcTo(1.5f, 1.5f, 0f, false, true, 17.5f, 20.5f)
        horizontalLineTo(9f)
        arcTo(1.5f, 1.5f, 0f, false, true, 7.5f, 19f)
        verticalLineTo(10.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 9f, 9f)
        close()
        moveTo(7.5f, 15f); horizontalLineTo(6f)
        arcTo(1.5f, 1.5f, 0f, false, true, 4.5f, 13.5f)
        verticalLineTo(5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 6f, 3.5f)
        horizontalLineTo(14.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 16f, 5f)
        verticalLineTo(7.5f)
    }
    val Monitor = icon("browserMonitor") {
        moveTo(4f, 5f); horizontalLineTo(20f)
        arcTo(1.5f, 1.5f, 0f, false, true, 21.5f, 6.5f)
        verticalLineTo(15f)
        arcTo(1.5f, 1.5f, 0f, false, true, 20f, 16.5f)
        horizontalLineTo(4f)
        arcTo(1.5f, 1.5f, 0f, false, true, 2.5f, 15f)
        verticalLineTo(6.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 4f, 5f)
        close()
        moveTo(9f, 20.5f); horizontalLineTo(15f)
        moveTo(12f, 16.5f); verticalLineTo(20.5f)
    }
    val FindInPage = icon("browserFind") {
        moveTo(6f, 3.5f); horizontalLineTo(14f); lineTo(18.5f, 8f)
        verticalLineTo(19f)
        arcTo(1.5f, 1.5f, 0f, false, true, 17f, 20.5f)
        horizontalLineTo(6f)
        arcTo(1.5f, 1.5f, 0f, false, true, 4.5f, 19f)
        verticalLineTo(5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 6f, 3.5f)
        close()
        moveTo(11f, 10.5f)
        arcTo(2.8f, 2.8f, 0f, true, true, 11f, 16.1f)
        arcTo(2.8f, 2.8f, 0f, true, true, 11f, 10.5f)
        moveTo(13.2f, 15.2f); lineTo(15.5f, 17.5f)
    }
    val TextSize = icon("browserTextSize") {
        moveTo(4f, 18f); lineTo(8.5f, 6f); lineTo(13f, 18f)
        moveTo(5.6f, 13.5f); horizontalLineTo(11.4f)
        moveTo(14.5f, 18f); lineTo(17f, 11f); lineTo(19.5f, 18f)
        moveTo(15.4f, 15.2f); horizontalLineTo(18.6f)
    }
}

private fun browserToast(message: String) {
    val context = BrowserSession.appContext ?: return
    Handler(Looper.getMainLooper()).post {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}

private fun browserLoad(tab: BrowserTabState, url: String) {
    if (url.isBlank()) return
    if (url.startsWith("videodl://", true)) {
        handleVideodlUrl(url)
        return
    }
    tab.error = null
    tab.httpError = null
    tab.url = url
    val webView = tab.webView
    if (webView == null) {
        tab.pendingUrl = url
    } else {
        webView.loadUrl(url)
    }
    BrowserSession.saveTabs()
}

private fun addSniffItem(tab: BrowserTabState, item: SniffItem) {
    // 只能在主线程改列表
    val key = normalizeSniffUrl(item.url)
    val index = tab.sniffItems.indexOfFirst { normalizeSniffUrl(it.url) == key }
    if (index < 0) {
        if (tab.sniffItems.size < 500) tab.sniffItems += item
    } else {
        val old = tab.sniffItems[index]
        val merged = old.copy(
            mimeType = old.mimeType.ifEmpty { item.mimeType },
            sizeBytes = if (old.sizeBytes >= 0) old.sizeBytes else item.sizeBytes,
            qualityHint = old.qualityHint.ifEmpty { item.qualityHint },
            referer = old.referer.ifEmpty { item.referer },
            width = if (old.width > 0) old.width else item.width,
            height = if (old.height > 0) old.height else item.height,
        )
        if (merged != old) tab.sniffItems[index] = merged
    }
}

/** 页面 JS 扫描：video/audio/img/source/a 链接 + performance 记录。 */
private const val SNIFF_SCAN_JS = """
(function(){
  var out=[]; var seen={};
  function add(url,kind,w,h){
    if(!url || typeof url!=='string') return;
    if(url.indexOf('http://')!==0 && url.indexOf('https://')!==0) return;
    if(seen[url]) return; seen[url]=1;
    out.push({url:url,kind:kind||'',w:w||0,h:h||0});
  }
  try{
    document.querySelectorAll('video').forEach(function(v){
      add(v.currentSrc||v.src,'video',v.videoWidth||0,v.videoHeight||0);
      if(v.poster) add(v.poster,'image',0,0);
    });
    document.querySelectorAll('audio').forEach(function(a){ add(a.currentSrc||a.src,'audio',0,0); });
    document.querySelectorAll('source[src]').forEach(function(s){ add(s.src,'',0,0); });
    document.querySelectorAll('img').forEach(function(img){
      add(img.currentSrc||img.src,'image',img.naturalWidth||0,img.naturalHeight||0);
    });
    document.querySelectorAll('a[href]').forEach(function(a){
      if(/\.(mp4|mkv|webm|mov|m4v|flv|mp3|flac|m4a|aac|ogg|opus|wav|jpg|jpeg|png|gif|webp|pdf|zip|rar|7z|apk|epub|m3u8|mpd)(\?|#|$)/i.test(a.href)){
        add(a.href,'',0,0);
      }
    });
    if(window.performance && performance.getEntriesByType){
      performance.getEntriesByType('resource').forEach(function(e){ add(e.name,'',0,0); });
    }
  }catch(e){}
  return JSON.stringify(out);
})()
"""

private fun runSniffScan(tab: BrowserTabState) {
    val webView = tab.webView ?: return
    if (tab.url.isEmpty()) return
    runCatching {
        webView.evaluateJavascript(SNIFF_SCAN_JS) { result ->
            if (result.isNullOrEmpty() || result == "null") return@evaluateJavascript
            runCatching {
                // evaluateJavascript 返回的是 JSON 编码的字符串
                val jsonText = JSONArray("[$result]").optString(0)
                val arr = JSONArray(jsonText)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val url = o.optString("url")
                    val kindHint = o.optString("kind")
                    val mimeHint = when (kindHint) {
                        "video" -> "video/*"
                        "audio" -> "audio/*"
                        "image" -> "image/*"
                        else -> ""
                    }
                    val item = makeSniffItem(
                        url = url,
                        mimeHint = if (mimeHint.endsWith("/*")) "" else mimeHint,
                        pageUrl = tab.url,
                        referer = tab.url,
                        width = o.optInt("w"),
                        height = o.optInt("h"),
                    ) ?: run {
                        // 元素类型明确但扩展名认不出的（无扩展名直链）也收下
                        val kind = when (kindHint) {
                            "video" -> SniffKind.VIDEO
                            "audio" -> SniffKind.AUDIO
                            "image" -> SniffKind.IMAGE
                            else -> null
                        }
                        if (kind != null &&
                            !isJunkSniffUrl(url, kind, o.optInt("w"), o.optInt("h"))
                        ) {
                            SniffItem(
                                url = url,
                                kind = kind,
                                qualityHint = sniffQualityHint(url),
                                fileName = sniffFileName(url, kind),
                                pageUrl = tab.url,
                                referer = tab.url,
                                width = o.optInt("w"),
                                height = o.optInt("h"),
                            )
                        } else {
                            null
                        }
                    }
                    if (item != null) addSniffItem(tab, item)
                }
            }
        }
    }
}

/** videodl://add?data=... 转成下载任务，不跳出 App。 */
private fun handleVideodlUrl(url: String): Boolean {
    val data = extractVideodlData(url) ?: return false
    val json = decodeVideodlJson(data) ?: run {
        browserToast("脚本转来的任务看不懂，已拦下")
        return true
    }
    val tasks = runCatching {
        val arr = if (json.trimStart().startsWith("[")) {
            JSONArray(json)
        } else {
            JSONArray().put(JSONObject(json))
        }
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            DownloadTask(
                title = o.optString("title"),
                page = o.optString("page"),
                author = o.optString("author"),
                num = o.optString("num"),
                thumb = o.optString("thumb"),
            )
        }.filter { it.page.isNotBlank() }
    }.getOrDefault(emptyList())
    if (tasks.isEmpty()) {
        browserToast("脚本转来的任务是空的")
        return true
    }
    val addTasks = BrowserSession.addTasks
    if (addTasks != null) {
        addTasks(tasks)
    } else {
        browserToast("已收到 ${tasks.size} 个任务")
    }
    return true
}

// ---- WebView 创建与客户端 ----

private fun mobileUserAgent(context: Context): String =
    runCatching {
        WebSettings.getDefaultUserAgent(context).replace("; wv", "")
    }.getOrDefault(
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    )

/** 电脑版/手机版 UA 切换，改完调用方 reload 即时生效。 */
private fun applyDesktopMode(tab: BrowserTabState) {
    val webView = tab.webView ?: return
    val settings = webView.settings
    settings.userAgentString =
        if (tab.desktop) DESKTOP_UA else mobileUserAgent(webView.context)
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true
}

/** 手势缩放开关应用到某个 WebView（关掉时双指放大没反应，文字缩放照常）。 */
private fun applyZoomSettings(webView: WebView) {
    with(webView.settings) {
        setSupportZoom(BrowserSession.gestureZoom)
        builtInZoomControls = BrowserSession.gestureZoom
        displayZoomControls = false
    }
}

private fun createBrowserWebView(context: Context, tab: BrowserTabState): WebView {
    val appContext = context.applicationContext
    // 用可换的 Context 包一层：显示时指向当前 Activity（弹窗/全屏需要），
    // 离开浏览器时换回 applicationContext，WebView 存在 object 里也不泄漏 Activity
    val wrapper = MutableContextWrapper(context)
    tab.contextWrapper = wrapper
    val webView = WebView(wrapper)
    webView.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    with(webView.settings) {
        javaScriptEnabled = true
        domStorageEnabled = !tab.incognito
        databaseEnabled = !tab.incognito
        mediaPlaybackRequiresUserGesture = false
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION")
        allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        allowUniversalAccessFromFileURLs = false
        setSupportMultipleWindows(true)
        // 网页自己自动开窗拦下；用户点出来的新窗口在 onCreateWindow 开新标签
        javaScriptCanOpenWindowsAutomatically = false
        useWideViewPort = true
        loadWithOverviewMode = true
        // 普通标签用默认缓存策略：后退/前进先用缓存里的页面，不白屏重载；
        // 无痕不写缓存
        cacheMode = if (tab.incognito) {
            WebSettings.LOAD_NO_CACHE
        } else {
            WebSettings.LOAD_DEFAULT
        }
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        saveFormData = !tab.incognito
        // 文字缩放真生效（设置里的百分比），不是写死的 100
        textZoom = BrowserSession.textZoom
    }
    applyZoomSettings(webView)
    // 记住登录：普通标签收 cookie 并在页面加载完 flush 落盘；
    // 无痕不收第三方 cookie（隔离限度见文件头注释）
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(webView, !tab.incognito)

    val bridge = GmBridge(appContext, tab.gmToken, webView)
    tab.bridge = bridge
    webView.addJavascriptInterface(bridge, "__SuiboGM")

    // 页内查找结果回调（高亮由 WebView 自己画）
    webView.setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
        tab.findActive = activeMatchOrdinal
        tab.findTotal = numberOfMatches
    }

    webView.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            val url = request.url.toString()
            val scheme = request.url.scheme?.lowercase() ?: ""
            if (scheme == "videodl") {
                handleVideodlUrl(url)
                return true
            }
            if (scheme == "http" || scheme == "https" || scheme == "about" ||
                scheme == "data" || scheme == "blob"
            ) {
                return false
            }
            if (scheme == "intent") {
                // 网页想拉起别的 App：有兜底网页地址就打开兜底地址，没有就拦下
                val fallback = Regex("S\\.browser_fallback_url=([^;]+)")
                    .find(url)?.groupValues?.get(1)
                    ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                if (!fallback.isNullOrEmpty() &&
                    (fallback.startsWith("http://") || fallback.startsWith("https://"))
                ) {
                    view.loadUrl(fallback)
                } else {
                    browserToast("已拦下跳到其他 App")
                }
                return true
            }
            browserToast("已拦下跳到其他 App")
            return true
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            val url = request.url.toString()
            if (!request.isForMainFrame) {
                if (BrowserSession.adBlock && isAdUrl(url)) {
                    return WebResourceResponse(
                        "text/plain", "utf-8", 200, "OK",
                        mapOf("Cache-Control" to "no-store"),
                        ByteArrayInputStream(ByteArray(0)),
                    )
                }
                val accept = request.requestHeaders["Accept"] ?: ""
                val mimeHint = accept.substringBefore(',').trim()
                    .takeIf { it.contains('/') && !it.contains('*') } ?: ""
                val item = makeSniffItem(
                    url = url,
                    mimeHint = mimeHint,
                    pageUrl = tab.url,
                    referer = request.requestHeaders["Referer"] ?: tab.url,
                )
                if (item != null) {
                    Handler(Looper.getMainLooper()).post { addSniffItem(tab, item) }
                }
            }
            return null
        }

        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            tab.error = null
            tab.httpError = null
            tab.findActive = 0
            tab.findTotal = 0
            tab.delayedScan?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
            if (url != "about:blank") {
                tab.url = url
                val pageKey = url.substringBefore('#')
                if (pageKey != tab.sniffPageUrl.substringBefore('#')) {
                    tab.sniffPageUrl = url
                    tab.sniffItems.clear()
                    tab.injectedScripts.clear()
                }
            }
            tab.canGoBack = view.canGoBack()
            tab.canGoForward = view.canGoForward()
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            // document-start 脚本尽量早注入（此时已是新页面上下文）
            injectUserScripts(
                view, appContext, url, "start", tab.gmToken, tab.injectedScripts,
            )
        }

        override fun onPageFinished(view: WebView, url: String) {
            tab.progress = 100
            if (url != "about:blank") tab.url = url
            tab.canGoBack = view.canGoBack()
            tab.canGoForward = view.canGoForward()
            if (!tab.incognito) {
                CookieManager.getInstance().flush()
                BrowserSession.saveTabs()
            }
            injectUserScripts(
                view, appContext, url, "end", tab.gmToken, tab.injectedScripts,
            )
            runSniffScan(tab)
            // 播放器经常晚加载，稍后再扫一次
            val scan = Runnable { runSniffScan(tab) }
            tab.delayedScan = scan
            Handler(Looper.getMainLooper()).postDelayed(scan, 2500)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (url == "about:blank") {
                tab.url = ""
            } else {
                tab.url = url
                if (!tab.incognito) {
                    BrowserSession.recordHistory(tab.title, url)
                    BrowserSession.saveTabs()
                }
            }
            tab.canGoBack = view.canGoBack()
            tab.canGoForward = view.canGoForward()
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            if (request.isForMainFrame) {
                tab.progress = 100
                tab.error = browserErrorMessage(error.errorCode)
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse,
        ) {
            // 404/500 这类：网站自己的错误页照常显示，上面加一条大白话横幅
            if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                tab.httpError = browserHttpErrorMessage(errorResponse.statusCode)
            }
        }

        override fun onReceivedSslError(
            view: WebView,
            handler: SslErrorHandler,
            error: SslError,
        ) {
            handler.cancel()
            tab.progress = 100
            tab.error = browserErrorMessage(-11)
        }
    }

    webView.webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            tab.progress = newProgress
            tab.canGoBack = view.canGoBack()
            tab.canGoForward = view.canGoForward()
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            if (!title.isNullOrBlank()) {
                tab.title = title
                if (!tab.incognito && tab.url.isNotEmpty()) {
                    BrowserSession.recordHistory(title, tab.url)
                    BrowserSession.saveTabs()
                }
            }
        }

        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: android.os.Message,
        ): Boolean {
            // 自动弹出的窗口直接拦；用户点出来的新窗口开成新标签
            if (!isUserGesture) {
                if (BrowserSession.adBlock) browserToast("已拦下一个弹窗")
                return false
            }
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            val temp = WebView(appContext)
            var captured = false
            temp.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    v: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    capture(request.url.toString())
                    return true
                }

                override fun onPageStarted(
                    v: WebView,
                    url: String,
                    favicon: android.graphics.Bitmap?,
                ) {
                    if (url != "about:blank") capture(url)
                }

                private fun capture(url: String) {
                    if (captured) return
                    captured = true
                    Handler(Looper.getMainLooper()).post {
                        runCatching { temp.destroy() }
                        when {
                            url.startsWith("videodl://", true) -> handleVideodlUrl(url)
                            BrowserSession.adBlock && isAdUrl(url) ->
                                browserToast("已拦下一个广告弹窗")
                            url.startsWith("http://", true) ||
                                url.startsWith("https://", true) ->
                                BrowserSession.newTab(incognito = tab.incognito, url = url)
                            else -> browserToast("已拦下跳到其他 App")
                        }
                    }
                }
            }
            transport.webView = temp
            resultMsg.sendToTarget()
            Handler(Looper.getMainLooper()).postDelayed({
                if (!captured) runCatching { temp.destroy() }
            }, 5000)
            return true
        }

        override fun onShowCustomView(
            view: View,
            callback: CustomViewCallback,
        ) {
            BrowserSession.fullscreenView = view
            BrowserSession.fullscreenCallback = callback
        }

        override fun onHideCustomView() {
            BrowserSession.fullscreenView = null
            BrowserSession.fullscreenCallback?.onCustomViewHidden()
            BrowserSession.fullscreenCallback = null
        }

        override fun onJsAlert(
            view: WebView,
            url: String,
            message: String,
            result: JsResult,
        ): Boolean {
            BrowserSession.jsDialog = BrowserJsDialog("alert", message, "", result, null)
            return true
        }

        override fun onJsConfirm(
            view: WebView,
            url: String,
            message: String,
            result: JsResult,
        ): Boolean {
            BrowserSession.jsDialog = BrowserJsDialog("confirm", message, "", result, null)
            return true
        }

        override fun onJsPrompt(
            view: WebView,
            url: String,
            message: String,
            defaultValue: String,
            result: JsPromptResult,
        ): Boolean {
            BrowserSession.jsDialog =
                BrowserJsDialog("prompt", message, defaultValue, null, result)
            return true
        }

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean {
            BrowserSession.fileChooserCallback?.onReceiveValue(null)
            BrowserSession.fileChooserCallback = filePathCallback
            val mimes = fileChooserParams.acceptTypes
                .filter { it.contains('/') }
                .toTypedArray()
            BrowserSession.fileChooserMimes =
                if (mimes.isEmpty()) arrayOf("*/*") else mimes
            BrowserSession.fileChooserRequest++
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            // 只放行受保护媒体（DRM 视频），摄像头/麦克风不给网页
            val protectedMedia = request.resources.filter {
                it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
            }.toTypedArray()
            if (protectedMedia.isNotEmpty()) {
                request.grant(protectedMedia)
            } else {
                request.deny()
            }
        }

        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            android.util.Log.d(
                "SuiboBrowser",
                "${consoleMessage.message()} (${consoleMessage.sourceId()})",
            )
            return true
        }
    }

    // 网页触发下载：先弹确认（文件名/大小/存隐私空间），确认了才转任务
    webView.setDownloadListener { url, _, contentDisposition, mimeType, contentLength ->
        if (url.startsWith("blob:", true) || url.startsWith("data:", true)) {
            browserToast("这种下载方式暂时不支持")
            return@setDownloadListener
        }
        if (url.startsWith("videodl://", true)) {
            handleVideodlUrl(url)
            return@setDownloadListener
        }
        val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val kind = sniffKindFromMime(mimeType ?: "")
            ?: classifySniffUrl(url)
            ?: SniffKind.FILE
        val task = DownloadTask(
            title = fileName.substringBeforeLast('.', fileName),
            page = url,
            directUrl = url,
            kind = kind.taskKind,
            mimeType = mimeType ?: "",
            referer = tab.url,
            cookie = runCatching {
                CookieManager.getInstance().getCookie(url) ?: ""
            }.getOrDefault(""),
            fileName = fileName,
        )
        BrowserSession.pendingDownload = BrowserPendingDownload(
            task = task,
            fileName = fileName,
            host = sniffUrlHost(url),
            sizeBytes = contentLength,
        )
    }

    webView.setOnLongClickListener {
        val hit = webView.hitTestResult
        when (hit.type) {
            WebView.HitTestResult.IMAGE_TYPE,
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                val extra = hit.extra
                if (!extra.isNullOrEmpty() &&
                    (extra.startsWith("http://") || extra.startsWith("https://"))
                ) {
                    BrowserSession.longPress = BrowserLongPress(extra, isImage = true)
                    true
                } else {
                    false
                }
            }
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                val extra = hit.extra
                if (!extra.isNullOrEmpty() &&
                    (extra.startsWith("http://") || extra.startsWith("https://"))
                ) {
                    BrowserSession.longPress = BrowserLongPress(extra, isImage = false)
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    tab.webView = webView
    applyDesktopMode(tab)
    if (tab.pendingUrl.isNotEmpty()) {
        val url = tab.pendingUrl
        tab.pendingUrl = ""
        tab.url = url
        webView.loadUrl(url)
    }
    return webView
}

// ---- 嗅探下载 ----

/** 把嗅探到的资源变成下载任务（带上 referer 和 cookie，很多直链没这些下不动）。 */
private fun buildSniffTasks(
    items: List<SniffItem>,
    pageTitle: String,
    saveToVault: Boolean = false,
): List<DownloadTask> {
    val usedTitles = mutableMapOf<String, Int>()
    return items.map { item ->
        val baseTitle = when {
            (item.kind == SniffKind.VIDEO || item.kind == SniffKind.AUDIO) &&
                pageTitle.isNotBlank() && pageTitle != "新标签" &&
                pageTitle != "无痕标签" -> pageTitle
            else -> item.fileName.substringBeforeLast('.', item.fileName)
        }.ifBlank { item.fileName }
        val count = (usedTitles[baseTitle] ?: 0) + 1
        usedTitles[baseTitle] = count
        val title = if (count > 1) "$baseTitle ($count)" else baseTitle
        DownloadTask(
            title = title,
            // page 填直链本身，避免同页多个资源被当成重复任务跳过
            page = item.url,
            thumb = if (item.kind == SniffKind.IMAGE) item.url else "",
            directUrl = item.url,
            kind = item.kind.taskKind,
            mimeType = item.mimeType,
            referer = item.referer.ifEmpty { item.pageUrl },
            cookie = runCatching {
                CookieManager.getInstance().getCookie(item.url) ?: ""
            }.getOrDefault(""),
            fileName = item.fileName,
            saveToVault = saveToVault,
        )
    }
}

/** HEAD 请求补文件大小；服务器不让 HEAD 就用 Range 探一下。拿不到返回 -1。 */
private suspend fun fetchSniffSize(item: SniffItem): Long = withContext(Dispatchers.IO) {
    if (sniffUrlExtension(item.url) == "m3u8" || sniffUrlExtension(item.url) == "mpd") {
        return@withContext -1L
    }
    fun open(method: String): HttpURLConnection =
        (URL(item.url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 6000
            readTimeout = 6000
            instanceFollowRedirects = true
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Mobile Safari/537.36",
            )
            if (item.referer.isNotEmpty()) setRequestProperty("Referer", item.referer)
            runCatching { CookieManager.getInstance().getCookie(item.url) }
                .getOrNull()?.let { setRequestProperty("Cookie", it) }
        }
    runCatching {
        val head = open("HEAD")
        try {
            if (head.responseCode in 200..299 && head.contentLengthLong > 0) {
                return@withContext head.contentLengthLong
            }
        } finally {
            head.disconnect()
        }
        val get = open("GET").apply { setRequestProperty("Range", "bytes=0-0") }
        try {
            val range = get.getHeaderField("Content-Range") ?: ""
            val total = range.substringAfterLast('/', "").toLongOrNull()
            if (total != null && total > 0) return@withContext total
            if (get.responseCode in 200..299 && get.contentLengthLong > 0) {
                return@withContext get.contentLengthLong
            }
        } finally {
            get.disconnect()
        }
        -1L
    }.getOrDefault(-1L)
}

/** 拉搜索引擎联想词（只发正在输入的词；失败/超时返回空，不打扰输入）。 */
private suspend fun fetchEngineSuggestions(
    engine: BrowserSearchEngine,
    query: String,
): List<String> = withContext(Dispatchers.IO) {
    runCatching {
        val conn = (URL(browserSuggestUrl(engine, query)).openConnection()
            as HttpURLConnection).apply {
            connectTimeout = 3000
            readTimeout = 3000
            instanceFollowRedirects = true
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Mobile Safari/537.36",
            )
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching emptyList()
            val body = conn.inputStream.use { input ->
                val bytes = input.readBytes()
                String(bytes.take(64 * 1024).toByteArray(), Charsets.UTF_8)
            }
            parseBrowserSuggestions(engine, body)
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(emptyList())
}

private fun sniffKindIcon(kind: SniffKind): ImageVector = when (kind) {
    SniffKind.VIDEO -> AppIcons.Play
    SniffKind.AUDIO -> AppIcons.MusicNote
    SniffKind.IMAGE -> AppIcons.ImageIcon
    SniffKind.FILE -> AppIcons.FileIcon
}

private fun demoSniffItems(): List<SniffItem> = listOf(
    SniffItem(
        url = "https://example.com/video/movie-1080p.mp4",
        kind = SniffKind.VIDEO, mimeType = "video/mp4",
        sizeBytes = 134_217_728, qualityHint = "1080p", fileName = "movie-1080p.mp4",
    ),
    SniffItem(
        url = "https://example.com/hls/master.m3u8",
        kind = SniffKind.VIDEO, mimeType = "application/vnd.apple.mpegurl",
        qualityHint = "分片流", fileName = "master.m3u8",
    ),
    SniffItem(
        url = "https://example.com/video/movie-720p.mp4",
        kind = SniffKind.VIDEO, mimeType = "video/mp4",
        sizeBytes = 62_914_560, qualityHint = "720p", fileName = "movie-720p.mp4",
    ),
    SniffItem(
        url = "https://example.com/audio/theme-song.mp3",
        kind = SniffKind.AUDIO, mimeType = "audio/mpeg",
        sizeBytes = 5_242_880, fileName = "theme-song.mp3",
    ),
    SniffItem(
        url = "https://example.com/img/poster.jpg",
        kind = SniffKind.IMAGE, mimeType = "image/jpeg",
        sizeBytes = 356_352, fileName = "poster.jpg", width = 1280, height = 720,
    ),
    SniffItem(
        url = "https://example.com/file/manual.pdf",
        kind = SniffKind.FILE, mimeType = "application/pdf",
        sizeBytes = 2_097_152, fileName = "manual.pdf",
    ),
)
internal fun browserSearchEngineHomeUrl(engine: BrowserSearchEngine): String = when (engine) {
    BrowserSearchEngine.BAIDU -> "https://www.baidu.com"
    BrowserSearchEngine.BING -> "https://www.bing.com"
    BrowserSearchEngine.GOOGLE -> "https://www.google.com"
}

/**
 * 没指定网址的新标签默认打开什么：普通标签打开所选搜索引擎主页；
 * 无痕标签返回空（空白起始页，不自动打开任何网页，起始页上只放
 * 当前搜索引擎一个入口）。地址栏搜索两种标签都用所选搜索引擎。
 */
internal fun browserDefaultNewTabUrl(engine: BrowserSearchEngine, incognito: Boolean): String =
    if (incognito) "" else browserSearchEngineHomeUrl(engine)

/** 老版本默认塞进书签的三个搜索引擎（标题+网址都对上才算默认的）。 */
internal fun isDefaultSearchBookmark(bookmark: BrowserBookmark): Boolean {
    val url = bookmark.url.trim().trimEnd('/')
    return (bookmark.title == "百度" && url == "https://www.baidu.com") ||
        (bookmark.title == "Bing" && url == "https://www.bing.com") ||
        (bookmark.title == "Google" && url == "https://www.google.com")
}

/** 去掉默认塞的搜索引擎书签，只留用户自己收藏的。 */
internal fun withoutDefaultSearchBookmarks(
    bookmarks: List<BrowserBookmark>,
): List<BrowserBookmark> = bookmarks.filterNot { isDefaultSearchBookmark(it) }

// ---- 嗅探列表筛选（纯逻辑，可单测）----

private const val SNIFF_MB_BYTES = 1024L * 1024L

/** 嗅探类型在界面上的名字（音频叫音乐，和音乐页一致）。 */
internal fun sniffKindDisplayLabel(kind: SniffKind): String = when (kind) {
    SniffKind.VIDEO -> "视频"
    SniffKind.AUDIO -> "音乐"
    SniffKind.IMAGE -> "图片"
    SniffKind.FILE -> "其他"
}

/**
 * 大小档位。范围含下限、不含上限：10MB 整算进「10–100MB」，
 * 100MB 整算进「100–500MB」，500MB 整算进「500MB以上」，不重叠。
 * CUSTOM 的范围由自定义输入决定，这里的上下限不用。
 */
internal enum class SniffSizePreset(
    val label: String,
    val key: String,
    val minBytes: Long?,
    val maxBytes: Long?,
) {
    ALL("全部大小", "all", null, null),
    UNDER_10_MB("10MB以下", "under10", null, 10L * SNIFF_MB_BYTES - 1),
    FROM_10_TO_100_MB("10–100MB", "10to100", 10L * SNIFF_MB_BYTES, 100L * SNIFF_MB_BYTES - 1),
    FROM_100_TO_500_MB("100–500MB", "100to500", 100L * SNIFF_MB_BYTES, 500L * SNIFF_MB_BYTES - 1),
    OVER_500_MB("500MB以上", "over500", 500L * SNIFF_MB_BYTES, null),
    CUSTOM("自定义", "custom", null, null),
    ;

    companion object {
        fun fromKey(key: String?): SniffSizePreset =
            entries.firstOrNull { it.key == key } ?: ALL
    }
}

/** 自定义大小解析结果：error 不为空表示填得不对（界面提示，筛选先按全部大小）。 */
internal data class SniffCustomSize(
    val minBytes: Long?,
    val maxBytes: Long?,
    val error: String?,
)

/**
 * 解析自定义最小/最大（MB，可填小数，空表示不限）。
 * 填错（不是数字、负数、最小比最大还大、两个都空）不崩，
 * 返回 error 说明，调用方按全部大小显示并把提示给用户看。
 * 自定义范围含两头：填 10 到 100，100MB 整也算在内。
 */
internal fun parseSniffCustomSizeMb(minText: String, maxText: String): SniffCustomSize {
    fun parseOne(text: String, which: String): Pair<Long?, String?> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return null to null
        val mb = cleaned.toDoubleOrNull()
            ?: return null to "${which}要填数字，比如 10 或 1.5"
        if (mb.isNaN() || mb.isInfinite() || mb < 0) {
            return null to "${which}不能是负数"
        }
        if (mb > 1_000_000.0) return null to "${which}填得太大了"
        return Math.round(mb * SNIFF_MB_BYTES) to null
    }
    val (minBytes, minError) = parseOne(minText, "最小大小")
    if (minError != null) return SniffCustomSize(null, null, minError)
    val (maxBytes, maxError) = parseOne(maxText, "最大大小")
    if (maxError != null) return SniffCustomSize(null, null, maxError)
    if (minBytes == null && maxBytes == null) {
        return SniffCustomSize(null, null, "填一个最小或最大大小，或者选上面的档位")
    }
    if (minBytes != null && maxBytes != null && minBytes > maxBytes) {
        return SniffCustomSize(null, null, "最小大小比最大大小还大，换过来填")
    }
    return SniffCustomSize(minBytes, maxBytes, null)
}

/** 一条资源的大小：先用资源自带的，再用后来补查到的；都不知道返回 -1。 */
internal fun sniffItemSizeBytes(item: SniffItem, sizes: Map<String, Long>): Long = when {
    item.sizeBytes > 0 -> item.sizeBytes
    (sizes[item.url] ?: -1L) > 0 -> sizes.getValue(item.url)
    else -> -1L
}

/** 搜索词对不对得上：文件名、链接、类型、清晰度、所在网站都算。 */
internal fun sniffItemMatchesQuery(item: SniffItem, query: String): Boolean {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return true
    return item.fileName.lowercase().contains(q) ||
        item.url.lowercase().contains(q) ||
        sniffKindDisplayLabel(item.kind).contains(q) ||
        item.kind.label.contains(q) ||
        item.qualityHint.lowercase().contains(q) ||
        sniffUrlHost(item.url).contains(q)
}

/**
 * 筛选结果。matched 是大小对得上的（或没选大小时的全部），
 * unknownSize 是大小还不知道的：选了具体大小范围时它们不被藏起来，
 * 单独一组排在最后；没选大小时 unknownSize 为空、它们混在 matched
 * 末尾（按大小排时大小未知的永远排最后，两个方向都一样）。
 */
internal data class SniffFilterOutcome(
    val matched: List<SniffItem>,
    val unknownSize: List<SniffItem>,
    val sizeRestricted: Boolean,
) {
    /** 界面上真正显示的全部（一键下载就下这些）。 */
    val shown: List<SniffItem> get() = matched + unknownSize
}

/**
 * 嗅探列表筛选：类型 + 大小（档位或自定义）+ 搜索词一起生效，
 * 再按大小排序。纯函数，不读界面状态，方便单测。
 * 自定义填错时按全部大小处理（不藏东西），错误提示由
 * parseSniffCustomSizeMb 单独拿。
 */
internal fun filterSniffItems(
    items: List<SniffItem>,
    sizes: Map<String, Long> = emptyMap(),
    kind: SniffKind? = null,
    sizePreset: SniffSizePreset = SniffSizePreset.ALL,
    customMinMbText: String = "",
    customMaxMbText: String = "",
    query: String = "",
    sortDescending: Boolean = true,
): SniffFilterOutcome {
    val (minBytes: Long?, maxBytes: Long?, sizeRestricted: Boolean) =
        when (sizePreset) {
        SniffSizePreset.ALL -> Triple(null, null, false)
        SniffSizePreset.CUSTOM -> {
            val custom = parseSniffCustomSizeMb(customMinMbText, customMaxMbText)
            if (custom.error != null) {
                Triple(null, null, false)
            } else {
                Triple(custom.minBytes, custom.maxBytes, true)
            }
        }
        else -> Triple(sizePreset.minBytes, sizePreset.maxBytes, true)
    }
    val byTypeAndQuery = items.filter { item ->
        (kind == null || item.kind == kind) && sniffItemMatchesQuery(item, query)
    }
    fun sizeOf(item: SniffItem): Long = sniffItemSizeBytes(item, sizes)
    fun byName(a: SniffItem, b: SniffItem): Int {
        val byFile = a.fileName.lowercase().compareTo(b.fileName.lowercase())
        return if (byFile != 0) byFile else a.url.compareTo(b.url)
    }
    val bySize = Comparator<SniffItem> { a, b ->
        val sizeA = sizeOf(a)
        val sizeB = sizeOf(b)
        when {
            // 大小未知的永远排最后
            sizeA < 0 && sizeB < 0 -> byName(a, b)
            sizeA < 0 -> 1
            sizeB < 0 -> -1
            sizeA != sizeB ->
                if (sortDescending) sizeB.compareTo(sizeA) else sizeA.compareTo(sizeB)
            else -> byName(a, b)
        }
    }
    if (!sizeRestricted) {
        return SniffFilterOutcome(
            matched = byTypeAndQuery.sortedWith(bySize),
            unknownSize = emptyList(),
            sizeRestricted = false,
        )
    }
    val matched = byTypeAndQuery.filter { item ->
        val size = sizeOf(item)
        size >= 0 &&
            (minBytes == null || size >= minBytes) &&
            (maxBytes == null || size <= maxBytes)
    }.sortedWith(bySize)
    val unknown = byTypeAndQuery
        .filter { sizeOf(it) < 0 }
        .sortedWith(Comparator { a, b -> byName(a, b) })
    return SniffFilterOutcome(matched, unknown, sizeRestricted = true)
}

/**
 * 类型标签上的个数：按当前大小+搜索条件算（点哪个类型会显示几个），
 * 大小未知也算在内，因为它们会显示出来。key 为 null 是「全部」。
 */
internal fun sniffTypeCounts(
    items: List<SniffItem>,
    sizes: Map<String, Long> = emptyMap(),
    sizePreset: SniffSizePreset = SniffSizePreset.ALL,
    customMinMbText: String = "",
    customMaxMbText: String = "",
    query: String = "",
): Map<SniffKind?, Int> {
    val counts = mutableMapOf<SniffKind?, Int>()
    val kinds = listOf<SniffKind?>(null) + SniffKind.entries
    for (kind in kinds) {
        counts[kind] = filterSniffItems(
            items = items,
            sizes = sizes,
            kind = kind,
            sizePreset = sizePreset,
            customMinMbText = customMinMbText,
            customMaxMbText = customMaxMbText,
            query = query,
        ).shown.size
    }
    return counts
}

@Composable
private fun SniffItemRow(item: SniffItem, sizeBytes: Long, onDownload: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(44.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(sniffKindIcon(item.kind), contentDescription = null)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.fileName.ifBlank { item.url },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOf(
                sniffKindDisplayLabel(item.kind),
                if (item.qualityHint == "分片流") "在线播放" else item.qualityHint,
                if (sizeBytes > 0) formatSize(sizeBytes) else "大小未知",
                if (item.width > 0 && item.height > 0) {
                    "${item.width}×${item.height}"
                } else "",
            ).filter { it.isNotEmpty() }.joinToString("  ·  ")
            Text(
                meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onDownload) {
            Icon(
                AppIcons.Download,
                contentDescription = "下载 ${item.fileName}",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * 嗅探列表（真实和 demo 共用）。sizes 是后来补查到的大小，key 是网址。
 * 类型/大小/搜索/排序都在这里；自定义大小和排序选择通过
 * onFilterPrefsChanged 存回浏览器设置，下次打开还在。
 */
@Composable
private fun SniffSheetContent(
    items: List<SniffItem>,
    sizes: Map<String, Long>,
    onDownload: (SniffItem, Boolean) -> Unit,
    onDownloadAll: (List<SniffItem>, Boolean) -> Unit,
    onRescan: () -> Unit,
    onOpenDownloads: () -> Unit,
    initialSizePreset: SniffSizePreset = SniffSizePreset.ALL,
    initialCustomMinMb: String = "",
    initialCustomMaxMb: String = "",
    initialSortDescending: Boolean = true,
    onFilterPrefsChanged: (
        preset: SniffSizePreset,
        customMinMb: String,
        customMaxMb: String,
        sortDescending: Boolean,
    ) -> Unit = { _, _, _, _ -> },
) {
    var category by remember { mutableStateOf<SniffKind?>(null) }
    var sizePreset by remember { mutableStateOf(initialSizePreset) }
    var customMinMb by remember { mutableStateOf(initialCustomMinMb) }
    var customMaxMb by remember { mutableStateOf(initialCustomMaxMb) }
    var sortDescending by remember { mutableStateOf(initialSortDescending) }
    var query by remember { mutableStateOf("") }
    // 下完直接存入隐私空间（单个和一键都按这个开关）
    var saveToVault by remember { mutableStateOf(false) }

    // 状态改完马上存（赋值是立刻生效的，直接读当前值）
    fun persist() {
        onFilterPrefsChanged(sizePreset, customMinMb, customMaxMb, sortDescending)
    }

    val outcome = filterSniffItems(
        items = items,
        sizes = sizes,
        kind = category,
        sizePreset = sizePreset,
        customMinMbText = customMinMb,
        customMaxMbText = customMaxMb,
        query = query,
        sortDescending = sortDescending,
    )
    val shown = outcome.shown
    val typeCounts = sniffTypeCounts(
        items = items,
        sizes = sizes,
        sizePreset = sizePreset,
        customMinMbText = customMinMb,
        customMaxMbText = customMaxMb,
        query = query,
    )
    val customError = if (sizePreset == SniffSizePreset.CUSTOM) {
        parseSniffCustomSizeMb(customMinMb, customMaxMb).error
    } else {
        null
    }
    val filterActive = category != null || query.isNotBlank() ||
        sizePreset != SniffSizePreset.ALL

    fun clearFilters() {
        category = null
        query = ""
        sizePreset = SniffSizePreset.ALL
        persist()
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // 列表高度随屏幕走，小屏上筛选区也不会把列表挤没
        val listMaxHeight = (maxHeight * 0.36f).coerceIn(150.dp, 360.dp)
        Column(
            Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    AppIcons.Radar,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    if (items.isEmpty()) "还没嗅探到资源" else "嗅探到 ${items.size} 个资源",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRescan) { Text("重新扫描") }
            }
            if (items.isEmpty()) {
                Text(
                    "这个页面暂时没发现能下的资源。等视频开始播放后再扫一次，或者换个页面试试。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 20.dp),
                )
            } else {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("搜文件名或链接") },
                    leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(AppIcons.Close, contentDescription = "清空搜索")
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppChip(
                        selected = category == null,
                        onClick = { category = null },
                        label = "全部 ${typeCounts[null] ?: 0}",
                    )
                    SniffKind.entries.forEach { kind ->
                        AppChip(
                            selected = category == kind,
                            onClick = { category = kind },
                            label = "${sniffKindDisplayLabel(kind)} ${typeCounts[kind] ?: 0}",
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SniffSizePreset.entries.forEach { preset ->
                        AppChip(
                            selected = sizePreset == preset,
                            onClick = {
                                sizePreset = preset
                                persist()
                            },
                            label = preset.label,
                        )
                    }
                }
                if (sizePreset == SniffSizePreset.CUSTOM) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = customMinMb,
                            onValueChange = { input ->
                                val cleaned = input.filter { it.isDigit() || it == '.' }
                                    .take(10)
                                customMinMb = cleaned
                                persist()
                            },
                            modifier = Modifier.weight(1f),
                            label = { Text("最小（MB）") },
                            placeholder = { Text("不限") },
                            singleLine = true,
                            isError = customError != null,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Next,
                            ),
                        )
                        Text(
                            "到",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = customMaxMb,
                            onValueChange = { input ->
                                val cleaned = input.filter { it.isDigit() || it == '.' }
                                    .take(10)
                                customMaxMb = cleaned
                                persist()
                            },
                            modifier = Modifier.weight(1f),
                            label = { Text("最大（MB）") },
                            placeholder = { Text("不限") },
                            singleLine = true,
                            isError = customError != null,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Done,
                            ),
                        )
                    }
                    Text(
                        customError
                            ?: "只显示这个大小范围内的，大小未知的会排在最后，不会被藏起来。",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (customError != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "按大小排",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AppChip(
                        selected = sortDescending,
                        onClick = {
                            sortDescending = true
                            persist()
                        },
                        label = "大到小",
                    )
                    AppChip(
                        selected = !sortDescending,
                        onClick = {
                            sortDescending = false
                            persist()
                        },
                        label = "小到大",
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "显示 ${shown.size} / 共 ${items.size} 个",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                if (filterActive) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { clearFilters() }) { Text("清除筛选") }
                    }
                }
                Spacer(Modifier.height(4.dp))
                if (shown.isEmpty()) {
                    Column(Modifier.padding(vertical = 16.dp)) {
                        Text(
                            "没有符合这些条件的资源。换个类型、大小或搜索词试试。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { clearFilters() }) {
                            Text("清除筛选，看全部")
                        }
                    }
                } else {
                    LazyColumn(
                        Modifier.heightIn(max = listMaxHeight),
                        contentPadding = PaddingValues(bottom = 10.dp),
                    ) {
                        if (outcome.sizeRestricted && outcome.unknownSize.isNotEmpty() &&
                            outcome.matched.isNotEmpty()
                        ) {
                            item(key = "__matched_header") {
                                Text(
                                    "符合大小的 ${outcome.matched.size} 个",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                                )
                            }
                        }
                        items(outcome.matched, key = { it.url }) { item ->
                            SniffItemRow(
                                item = item,
                                sizeBytes = sniffItemSizeBytes(item, sizes),
                                onDownload = { onDownload(item, saveToVault) },
                            )
                        }
                        if (outcome.unknownSize.isNotEmpty()) {
                            item(key = "__unknown_header") {
                                Surface(
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(top = 10.dp, bottom = 2.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor =
                                        MaterialTheme.colorScheme.onSurfaceVariant,
                                ) {
                                    Text(
                                        "大小未知的 ${outcome.unknownSize.size} 个：" +
                                            "还不知道它们有多大，所以没被大小筛选藏起来，" +
                                            "排在最后。一键下载也会带上它们。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(
                                            horizontal = 12.dp,
                                            vertical = 10.dp,
                                        ),
                                    )
                                }
                            }
                            items(outcome.unknownSize, key = { it.url }) { item ->
                                SniffItemRow(
                                    item = item,
                                    sizeBytes = sniffItemSizeBytes(item, sizes),
                                    onDownload = { onDownload(item, saveToVault) },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    AppIcons.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "下完存入隐私空间",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = saveToVault,
                    onCheckedChange = { saveToVault = it },
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { onDownloadAll(shown, saveToVault) },
                    enabled = shown.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        when {
                            shown.isEmpty() -> "一键下载"
                            filterActive -> "一键下载筛出的 ${shown.size} 个"
                            else -> "一键下载全部 ${shown.size} 个"
                        },
                        maxLines = 1,
                    )
                }
                OutlinedButton(onClick = onOpenDownloads) { Text("下载列表") }
            }
            // 底部留白，免得最后一行贴着屏幕底边/导航栏
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ---- 浏览器主界面 ----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserTab(
    store: Store,
    demo: Boolean,
    sniffSheetInitiallyOpen: Boolean = false,
    onAddDownloadTasks: (List<DownloadTask>) -> Unit,
    onOpenDownloads: () -> Unit,
    onExpectExternalUi: (Boolean) -> Unit,
    onClose: () -> Unit = {},
) {
    if (demo) {
        DemoBrowser(
            sniffSheetInitiallyOpen = sniffSheetInitiallyOpen,
            onOpenDownloads = onOpenDownloads,
            onClose = onClose,
        )
        return
    }
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val clipboard = LocalClipboardManager.current
    BrowserSession.ensureLoaded(context)
    if (BrowserSession.tabs.isEmpty()) BrowserSession.newTab()
    val tab = BrowserSession.activeTab() ?: BrowserSession.newTab()
    SideEffect { BrowserSession.addTasks = onAddDownloadTasks }

    var addressValue by remember { mutableStateOf(TextFieldValue(tab.url)) }
    var addressFocused by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var showSniff by remember { mutableStateOf(sniffSheetInitiallyOpen) }
    var showTabs by remember { mutableStateOf(false) }
    var showBookmarksHistory by remember { mutableStateOf(false) }
    var bookmarksMode by remember { mutableIntStateOf(0) } // 0 书签 1 历史
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showZoomDialog by remember { mutableStateOf(false) }
    var showFind by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    val findFocusRequester = remember { FocusRequester() }
    // 书签编辑弹窗：null 没开；非 null 是正在编辑的标题文字
    var bookmarkDialogTitle by remember { mutableStateOf<String?>(null) }
    var bookmarkDialogIsNew by remember { mutableStateOf(true) }
    var engineSuggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    val sniffSizes = remember { mutableStateMapOf<String, Long>() }
    val sniffSizeFetching = remember { mutableSetOf<String>() }

    // 文字缩放双向同步：浏览器设置组改的是 BrowserSession.textZoom，
    // Store.settings.browserTextZoom 是同一件事的另一份记录。
    // 谁变了就把另一份对齐；第一次进来时浏览器存档优先，
    // 没存过就用 Store 里的值。
    var lastSyncedZoom by remember { mutableIntStateOf(-1) }
    LaunchedEffect(store.settings.browserTextZoom, BrowserSession.textZoom) {
        val storeZoom = clampBrowserTextZoom(store.settings.browserTextZoom)
        val sessionZoom = BrowserSession.textZoom
        when {
            lastSyncedZoom == -1 -> {
                if (!BrowserSession.textZoomFromPrefs && storeZoom != sessionZoom) {
                    BrowserSession.updateTextZoom(storeZoom)
                } else if (storeZoom != sessionZoom) {
                    store.updateSettings { it.copy(browserTextZoom = sessionZoom) }
                }
                lastSyncedZoom = BrowserSession.textZoom
            }
            sessionZoom != lastSyncedZoom -> {
                store.updateSettings { it.copy(browserTextZoom = sessionZoom) }
                lastSyncedZoom = sessionZoom
            }
            storeZoom != lastSyncedZoom -> {
                BrowserSession.updateTextZoom(storeZoom)
                lastSyncedZoom = storeZoom
            }
        }
    }

    LaunchedEffect(tab.id, tab.url) {
        if (!addressFocused) addressValue = TextFieldValue(tab.url)
    }
    LaunchedEffect(tab.id) {
        BrowserSession.tabs.forEach { other ->
            if (other.id == tab.id) {
                runCatching { other.webView?.onResume() }
            } else {
                runCatching { other.webView?.onPause() }
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { BrowserSession.activeTab()?.webView?.onPause() }
            runCatching { CookieManager.getInstance().flush() }
            BrowserSession.saveTabs()
            val appCtx = BrowserSession.appContext
            if (appCtx != null) {
                BrowserSession.tabs.forEach { it.contextWrapper?.baseContext = appCtx }
            }
        }
    }

    // 地址栏联想：输入停顿一下再去问搜索引擎（只问搜索词，不问网址）
    LaunchedEffect(addressFocused, addressValue.text, BrowserSession.engine) {
        val query = addressValue.text.trim()
        if (!addressFocused || tab.incognito ||
            browserAddressKind(query) != BrowserAddressKind.SEARCH ||
            query.isEmpty()
        ) {
            engineSuggestions = emptyList()
            return@LaunchedEffect
        }
        delay(280)
        engineSuggestions = fetchEngineSuggestions(BrowserSession.engine, query)
    }

    // 页内查找：输入就高亮全部，计数由 WebView 回调更新
    LaunchedEffect(showFind, findQuery, tab.id) {
        val webView = tab.webView
        if (!showFind || findQuery.isBlank()) {
            runCatching { webView?.clearMatches() }
            tab.findActive = 0
            tab.findTotal = 0
        } else {
            runCatching { webView?.findAllAsync(findQuery) }
        }
    }
    LaunchedEffect(showFind) {
        if (showFind) runCatching { findFocusRequester.requestFocus() }
    }

    // 打开嗅探列表时异步补文件大小
    LaunchedEffect(showSniff, tab.sniffItems.size) {
        if (!showSniff) return@LaunchedEffect
        val missing = tab.sniffItems.filter {
            it.sizeBytes < 0 && it.url !in sniffSizes && it.url !in sniffSizeFetching
        }
        if (missing.isEmpty()) return@LaunchedEffect
        sniffSizeFetching += missing.map { it.url }
        coroutineScope {
            missing.chunked(4).forEach { chunk ->
                chunk.map { item ->
                    async {
                        val size = fetchSniffSize(item)
                        if (size > 0) sniffSizes[item.url] = size
                    }
                }.awaitAll()
            }
        }
    }

    // 网页要选文件（上传等）
    val fileChooserLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        onExpectExternalUi(false)
        val callback = BrowserSession.fileChooserCallback
        BrowserSession.fileChooserCallback = null
        callback?.onReceiveValue(
            if (uris.isEmpty()) null else uris.toTypedArray()
        )
    }
    LaunchedEffect(BrowserSession.fileChooserRequest) {
        if (BrowserSession.fileChooserRequest > 0 &&
            BrowserSession.fileChooserCallback != null
        ) {
            onExpectExternalUi(true)
            runCatching { fileChooserLauncher.launch(BrowserSession.fileChooserMimes) }
        }
    }

    // 全屏视频时藏起系统栏
    val activity = context as? Activity
    val fullscreenView = BrowserSession.fullscreenView
    LaunchedEffect(fullscreenView) {
        val window = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (fullscreenView != null) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun exitFullscreen() {
        BrowserSession.fullscreenView = null
        BrowserSession.fullscreenCallback?.onCustomViewHidden()
        BrowserSession.fullscreenCallback = null
    }

    fun closeFind() {
        showFind = false
        findQuery = ""
    }

    BackHandler {
        when {
            BrowserSession.fullscreenView != null -> exitFullscreen()
            BrowserSession.jsDialog != null -> {
                val dialog = BrowserSession.jsDialog!!
                BrowserSession.jsDialog = null
                runCatching { dialog.result?.cancel() }
                runCatching { dialog.promptResult?.cancel() }
            }
            BrowserSession.pendingDownload != null ->
                BrowserSession.pendingDownload = null
            BrowserSession.longPress != null -> BrowserSession.longPress = null
            showFind -> closeFind()
            showSniff -> showSniff = false
            showTabs -> showTabs = false
            showBookmarksHistory -> showBookmarksHistory = false
            showSettingsSheet -> showSettingsSheet = false
            menuOpen -> menuOpen = false
            addressFocused -> focusManager.clearFocus()
            tab.url.isNotEmpty() && tab.webView?.canGoBack() == true ->
                tab.webView?.goBack()
            else -> onClose()
        }
    }

    fun submitAddress() {
        val target = resolveBrowserAddress(addressValue.text, BrowserSession.engine)
        focusManager.clearFocus()
        if (target.isNotEmpty()) browserLoad(tab, target)
    }

    fun downloadSniff(items: List<SniffItem>, saveToVault: Boolean) {
        if (items.isEmpty()) return
        onAddDownloadTasks(buildSniffTasks(items, tab.title, saveToVault))
    }

    fun goHome() {
        if (tab.incognito) {
            // 无痕主页就是空白起始页，不自动打开网页
            tab.sniffItems.clear()
            tab.title = "无痕标签"
            tab.url = ""
            tab.error = null
            tab.httpError = null
            tab.webView?.loadUrl("about:blank")
        } else {
            browserLoad(tab, browserSearchEngineHomeUrl(BrowserSession.engine))
        }
    }

    val isBookmarked = tab.url.isNotEmpty() &&
        BrowserSession.bookmarks.any { it.url == tab.url }

    fun openBookmarkDialog() {
        if (tab.url.isEmpty()) {
            browserToast("先打开一个网页再收藏")
            return
        }
        val existing = BrowserSession.bookmarks.firstOrNull { it.url == tab.url }
        bookmarkDialogIsNew = existing == null
        bookmarkDialogTitle = existing?.title
            ?: tab.title.takeIf { it.isNotBlank() && it != "新标签" && it != "无痕标签" }
            ?: sniffUrlHost(tab.url)
    }

    // 浏览器不在 Scaffold 里，根部必须自己给背景和文字色，
    // 不然深色模式下默认黑字贴黑底。
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Column(Modifier.fillMaxSize()) {
            // ---- 顶栏：后退/前进 + 地址栏 + 刷新/停止 ----
            Surface(
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 不写死 tint：可用时是 onSurface，禁用时自动变灰但看得清
                    IconButton(
                        onClick = { tab.webView?.goBack() },
                        enabled = tab.canGoBack,
                    ) {
                        Icon(AppIcons.ArrowBack, contentDescription = "后退")
                    }
                    IconButton(
                        onClick = { tab.webView?.goForward() },
                        enabled = tab.canGoForward,
                    ) {
                        Icon(BrowserIcons.ArrowForward, contentDescription = "前进")
                    }
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        Column(
                            Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            // 没在输入时，上面一行是页面标题，下面一行是网址，
                            // 一眼能看清现在在哪个页面；点下去编辑时只留网址。
                            if (!addressFocused && tab.url.isNotEmpty()) {
                                Text(
                                    tab.title.takeIf {
                                        it.isNotBlank() && it != "新标签" &&
                                            it != "无痕标签"
                                    } ?: sniffUrlHost(tab.url).ifEmpty { tab.url },
                                    style = MaterialTheme.typography.bodyMedium
                                        .copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    when {
                                        tab.incognito -> AppIcons.EyeOff
                                        browserIsSecureUrl(tab.url) -> AppIcons.Lock
                                        tab.url.startsWith("http://") -> AppIcons.Info
                                        else -> AppIcons.Search
                                    },
                                    contentDescription = when {
                                        tab.incognito -> "无痕标签"
                                        browserIsSecureUrl(tab.url) -> "连接安全"
                                        tab.url.startsWith("http://") -> "连接不安全"
                                        else -> null
                                    },
                                    modifier = Modifier.size(16.dp),
                                    tint = if (browserIsSecureUrl(tab.url) &&
                                        !tab.incognito
                                    ) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                Spacer(Modifier.width(6.dp))
                                BasicTextField(
                                    value = addressValue,
                                    onValueChange = { addressValue = it },
                                    modifier = Modifier
                                        .weight(1f)
                                        .onFocusChanged { state ->
                                            addressFocused = state.isFocused
                                            if (state.isFocused) {
                                                addressValue = addressValue.copy(
                                                    selection = TextRange(
                                                        0, addressValue.text.length,
                                                    )
                                                )
                                            }
                                        },
                                    singleLine = true,
                                    textStyle = if (addressFocused) {
                                        MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    } else {
                                        MaterialTheme.typography.bodySmall.copy(
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                        )
                                    },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Uri,
                                        imeAction = ImeAction.Go,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onGo = { submitAddress() },
                                    ),
                                    decorationBox = { inner ->
                                        if (addressValue.text.isEmpty()) {
                                            Text(
                                                if (tab.incognito) {
                                                    "无痕：输入网址，或用" +
                                                        "${BrowserSession.engine.label}搜索"
                                                } else {
                                                    "输入网址，或用" +
                                                        "${BrowserSession.engine.label}搜索"
                                                },
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme
                                                    .onSurfaceVariant,
                                                maxLines = 1,
                                            )
                                        }
                                        inner()
                                    },
                                )
                                if (addressFocused && addressValue.text.isNotEmpty()) {
                                    Icon(
                                        AppIcons.Close,
                                        contentDescription = "清空",
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clickable {
                                                addressValue = TextFieldValue("")
                                            },
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    IconButton(
                        onClick = {
                            if (tab.isLoading) {
                                tab.webView?.stopLoading()
                                tab.progress = 100
                            } else if (tab.url.isNotEmpty()) {
                                tab.error = null
                                tab.httpError = null
                                tab.webView?.reload()
                            }
                        },
                        enabled = tab.url.isNotEmpty() || tab.isLoading,
                    ) {
                        Icon(
                            if (tab.isLoading) AppIcons.Close else AppIcons.Refresh,
                            contentDescription = if (tab.isLoading) {
                                "停止加载"
                            } else {
                                "刷新页面"
                            },
                        )
                    }
                }
            }
            // 加载进度条（占固定高度，加载完不跳动）
            Box(Modifier.fillMaxWidth().height(3.dp)) {
                if (tab.isLoading) {
                    LinearProgressIndicator(
                        progress = { tab.progress / 100f },
                        modifier = Modifier.fillMaxWidth().height(3.dp),
                    )
                }
            }

            // ---- 地址栏联想：书签/历史 + 搜索引擎联想 ----
            if (addressFocused && addressValue.text.trim().isNotEmpty()) {
                val query = addressValue.text.trim()
                val suggestions = mergeBrowserSuggestions(
                    query = query,
                    bookmarks = BrowserSession.bookmarks.toList(),
                    history = BrowserSession.history.toList(),
                    engineSuggestions = engineSuggestions,
                    engine = BrowserSession.engine,
                )
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(max = 380.dp),
                ) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        // 第一行永远是「就按输入的打开/搜索」
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { submitAddress() }
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (browserAddressKind(query) ==
                                    BrowserAddressKind.URL
                                ) {
                                    AppIcons.Globe
                                } else {
                                    AppIcons.Search
                                },
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(14.dp))
                            Text(
                                if (browserAddressKind(query) ==
                                    BrowserAddressKind.URL
                                ) {
                                    "打开 $query"
                                } else {
                                    "用${BrowserSession.engine.label}搜索「$query」"
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        suggestions.forEach { suggestion ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        focusManager.clearFocus()
                                        browserLoad(tab, suggestion.url)
                                    }
                                    .padding(horizontal = 20.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    when {
                                        suggestion.isSearch -> AppIcons.Search
                                        suggestion.isBookmark -> AppIcons.Bookmark
                                        else -> AppIcons.History
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        suggestion.title,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        suggestion.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            // 404/500 等横幅（页面本身照常显示）
            tab.httpError?.let { httpError ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            httpError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            tab.httpError = null
                            tab.webView?.reload()
                        }) { Text("重试") }
                        IconButton(onClick = { tab.httpError = null }) {
                            Icon(
                                AppIcons.Close,
                                contentDescription = "关掉提示",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // ---- 网页 ----
            Box(Modifier.weight(1f).fillMaxWidth()) {
                key(tab.id) {
                    AndroidView(
                        factory = { ctx ->
                            val webView = tab.webView
                                ?: createBrowserWebView(ctx, tab)
                            tab.contextWrapper?.baseContext = ctx
                            (webView.parent as? ViewGroup)?.removeView(webView)
                            webView
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (tab.url.isEmpty()) {
                    BrowserStartPage(
                        incognito = tab.incognito,
                        onOpen = { url -> browserLoad(tab, url) },
                    )
                }
                tab.error?.let { error ->
                    if (tab.url.isNotEmpty()) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(MaterialTheme.colorScheme.background),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                Modifier.padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Surface(
                                    modifier = Modifier.size(80.dp),
                                    shape = RoundedCornerShape(28.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            AppIcons.Globe,
                                            contentDescription = null,
                                            modifier = Modifier.size(38.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(18.dp))
                                Text(
                                    error,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    browserDisplayUrl(tab.url),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(18.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(onClick = {
                                        tab.error = null
                                        tab.webView?.reload()
                                    }) { Text("重试") }
                                    if (tab.canGoBack) {
                                        OutlinedButton(onClick = {
                                            tab.error = null
                                            tab.webView?.goBack()
                                        }) { Text("回上一页") }
                                    }
                                    OutlinedButton(onClick = {
                                        tab.error = null
                                        goHome()
                                    }) { Text("主页") }
                                }
                            }
                        }
                    }
                }
            }

            // ---- 页内查找条 ----
            if (showFind) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    BrowserIcons.FindInPage,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.width(8.dp))
                                BasicTextField(
                                    value = findQuery,
                                    onValueChange = { findQuery = it },
                                    modifier = Modifier.weight(1f)
                                        .focusRequester(findFocusRequester),
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium
                                        .copy(
                                            color = MaterialTheme.colorScheme.onSurface,
                                        ),
                                    keyboardOptions = KeyboardOptions(
                                        imeAction = ImeAction.Search,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onSearch = {
                                            tab.webView?.findNext(true)
                                        },
                                    ),
                                    decorationBox = { inner ->
                                        if (findQuery.isEmpty()) {
                                            Text(
                                                "查找页内文字",
                                                style = MaterialTheme.typography
                                                    .bodyMedium,
                                                color = MaterialTheme.colorScheme
                                                    .onSurfaceVariant,
                                            )
                                        }
                                        inner()
                                    },
                                )
                                val countLabel = browserFindCountLabel(
                                    findQuery, tab.findActive, tab.findTotal,
                                )
                                if (countLabel.isNotEmpty()) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        countLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = { tab.webView?.findNext(false) },
                            enabled = tab.findTotal > 0,
                        ) {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = "上一个",
                                modifier = Modifier.size(20.dp).rotate(180f),
                            )
                        }
                        IconButton(
                            onClick = { tab.webView?.findNext(true) },
                            enabled = tab.findTotal > 0,
                        ) {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = "下一个",
                            )
                        }
                        IconButton(onClick = { closeFind() }) {
                            Icon(AppIcons.Close, contentDescription = "关闭查找")
                        }
                    }
                }
            }

            // ---- 底栏：主页 / 书签 / 嗅探 / 标签 / 菜单 ----
            Surface(
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { goHome() }) {
                        Icon(
                            BrowserIcons.Home,
                            contentDescription = if (tab.incognito) {
                                "主页"
                            } else {
                                "主页，打开${BrowserSession.engine.label}"
                            },
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(onClick = { openBookmarkDialog() }) {
                        Icon(
                            AppIcons.Bookmark,
                            contentDescription = if (isBookmarked) {
                                "已收藏，点开改标题或取消"
                            } else {
                                "收藏这个页面"
                            },
                            tint = if (isBookmarked) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    // 嗅探按钮带数量，一眼能找到
                    Button(
                        onClick = {
                            runSniffScan(tab)
                            showSniff = true
                        },
                        modifier = Modifier.widthIn(max = 190.dp)
                            .padding(horizontal = 4.dp),
                        contentPadding = PaddingValues(
                            horizontal = 14.dp,
                            vertical = 10.dp,
                        ),
                    ) {
                        Icon(
                            AppIcons.Radar,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (tab.sniffItems.isEmpty()) {
                                "嗅探资源"
                            } else {
                                "嗅探到 ${tab.sniffItems.size} 个"
                            },
                            maxLines = 1,
                        )
                    }
                    IconButton(onClick = { showTabs = true }) {
                        BadgedBox(
                            badge = {
                                Badge(
                                    containerColor =
                                        MaterialTheme.colorScheme.primary,
                                    contentColor =
                                        MaterialTheme.colorScheme.onPrimary,
                                ) { Text("${BrowserSession.tabs.size}") }
                            },
                        ) {
                            Icon(
                                AppIcons.TabsIcon,
                                contentDescription =
                                    "标签页，共 ${BrowserSession.tabs.size} 个",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                AppIcons.MoreVert,
                                contentDescription = "更多浏览器功能",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("新标签页") },
                                leadingIcon = { Icon(AppIcons.Add, null) },
                                onClick = {
                                    menuOpen = false
                                    BrowserSession.newTab()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("新无痕标签") },
                                leadingIcon = { Icon(AppIcons.EyeOff, null) },
                                onClick = {
                                    menuOpen = false
                                    BrowserSession.newTab(incognito = true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("书签") },
                                leadingIcon = { Icon(AppIcons.Bookmark, null) },
                                onClick = {
                                    menuOpen = false
                                    bookmarksMode = 0
                                    showBookmarksHistory = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("历史记录") },
                                leadingIcon = { Icon(AppIcons.History, null) },
                                onClick = {
                                    menuOpen = false
                                    bookmarksMode = 1
                                    showBookmarksHistory = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("下载列表") },
                                leadingIcon = { Icon(AppIcons.Download, null) },
                                onClick = {
                                    menuOpen = false
                                    onOpenDownloads()
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("查找页内文字") },
                                leadingIcon = { Icon(BrowserIcons.FindInPage, null) },
                                onClick = {
                                    menuOpen = false
                                    showFind = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("电脑版网页") },
                                leadingIcon = { Icon(BrowserIcons.Monitor, null) },
                                trailingIcon = {
                                    Switch(
                                        checked = tab.desktop,
                                        onCheckedChange = null,
                                    )
                                },
                                onClick = {
                                    tab.desktop = !tab.desktop
                                    applyDesktopMode(tab)
                                    BrowserSession.saveTabs()
                                    if (tab.url.isNotEmpty()) tab.webView?.reload()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("拦截广告和弹窗") },
                                leadingIcon = { Icon(AppIcons.Shield, null) },
                                trailingIcon = {
                                    Switch(
                                        checked = BrowserSession.adBlock,
                                        onCheckedChange = null,
                                    )
                                },
                                onClick = {
                                    BrowserSession.adBlock = !BrowserSession.adBlock
                                    BrowserSession.saveSettings()
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text("页面缩放 ${BrowserSession.textZoom}%")
                                },
                                leadingIcon = { Icon(BrowserIcons.TextSize, null) },
                                onClick = {
                                    menuOpen = false
                                    showZoomDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text("搜索引擎：${BrowserSession.engine.label}")
                                },
                                leadingIcon = { Icon(AppIcons.Search, null) },
                                onClick = {
                                    val entries = BrowserSearchEngine.entries
                                    val next = entries[
                                        (entries.indexOf(BrowserSession.engine) + 1) %
                                            entries.size
                                    ]
                                    BrowserSession.engine = next
                                    BrowserSession.saveSettings()
                                    browserToast(
                                        "搜索引擎换成 ${next.label}，" +
                                            "新标签和地址栏搜索马上用它"
                                    )
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    Text(if (isBookmarked) "编辑书签" else "添加到书签")
                                },
                                leadingIcon = { Icon(AppIcons.Bookmark, null) },
                                onClick = {
                                    menuOpen = false
                                    openBookmarkDialog()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("复制链接") },
                                leadingIcon = { Icon(BrowserIcons.Copy, null) },
                                onClick = {
                                    menuOpen = false
                                    if (tab.url.isNotEmpty()) {
                                        clipboard.setText(AnnotatedString(tab.url))
                                        browserToast("链接已复制")
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("分享链接") },
                                leadingIcon = { Icon(BrowserIcons.Share, null) },
                                onClick = {
                                    menuOpen = false
                                    if (tab.url.isNotEmpty()) {
                                        onExpectExternalUi(true)
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(
                                                Intent.EXTRA_TEXT,
                                                "${tab.title}\n${tab.url}",
                                            )
                                        }
                                        runCatching {
                                            context.startActivity(
                                                Intent.createChooser(intent, "分享链接")
                                            )
                                        }
                                    }
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("浏览器设置") },
                                leadingIcon = { Icon(AppIcons.Settings, null) },
                                onClick = {
                                    menuOpen = false
                                    showSettingsSheet = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("关闭浏览器") },
                                leadingIcon = { Icon(AppIcons.Close, null) },
                                onClick = {
                                    menuOpen = false
                                    onClose()
                                },
                            )
                        }
                    }
                }
            }
        }

        // 全屏视频
        fullscreenView?.let { view ->
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AndroidView(
                    factory = {
                        (view.parent as? ViewGroup)?.removeView(view)
                        view
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    // 嗅探列表
    if (showSniff) {
        ModalBottomSheet(
            onDismissRequest = { showSniff = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            SniffSheetContent(
                items = tab.sniffItems.toList(),
                sizes = sniffSizes,
                onDownload = { item, vault -> downloadSniff(listOf(item), vault) },
                onDownloadAll = { items, vault -> downloadSniff(items, vault) },
                onRescan = { runSniffScan(tab) },
                onOpenDownloads = {
                    showSniff = false
                    onOpenDownloads()
                },
                initialSizePreset = BrowserSession.sniffSizePreset,
                initialCustomMinMb = BrowserSession.sniffCustomMinMb,
                initialCustomMaxMb = BrowserSession.sniffCustomMaxMb,
                initialSortDescending = BrowserSession.sniffSortDescending,
                onFilterPrefsChanged = { preset, minMb, maxMb, descending ->
                    BrowserSession.saveSniffFilterPrefs(
                        preset, minMb, maxMb, descending,
                    )
                },
            )
        }
    }

    // 标签页列表
    if (showTabs) {
        BrowserTabsSheet(
            activeTabId = tab.id,
            onDismiss = { showTabs = false },
        )
    }

    // 书签 / 历史
    if (showBookmarksHistory) {
        BrowserBookmarksHistorySheet(
            mode = bookmarksMode,
            onModeChange = { bookmarksMode = it },
            onDismiss = { showBookmarksHistory = false },
            onOpen = { url ->
                showBookmarksHistory = false
                browserLoad(tab, url)
            },
        )
    }

    // 浏览器设置（和设置页里同一组内容）
    if (showSettingsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSettingsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().fillMaxHeight(0.92f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                Text(
                    "浏览器与脚本",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                BrowserScriptsSettingsGroup(
                    demo = false,
                    onExpectExternalUi = onExpectExternalUi,
                )
            }
        }
    }

    // 页面缩放
    if (showZoomDialog) {
        BrowserZoomDialog(
            textZoom = BrowserSession.textZoom,
            gestureZoom = BrowserSession.gestureZoom,
            onTextZoom = { BrowserSession.updateTextZoom(it) },
            onGestureZoom = { BrowserSession.updateGestureZoom(it) },
            onDismiss = { showZoomDialog = false },
        )
    }

    // 添加/编辑书签（标题可改）
    bookmarkDialogTitle?.let { initialTitle ->
        BrowserBookmarkEditDialog(
            initialTitle = initialTitle,
            url = tab.url,
            isNew = bookmarkDialogIsNew,
            onSave = { title ->
                val existing = BrowserSession.bookmarks
                    .firstOrNull { it.url == tab.url }
                if (existing != null) {
                    val index = BrowserSession.bookmarks.indexOf(existing)
                    BrowserSession.bookmarks[index] =
                        BrowserBookmark(title.ifBlank { sniffUrlHost(tab.url) }, tab.url)
                } else {
                    BrowserSession.bookmarks.add(
                        0,
                        BrowserBookmark(title.ifBlank { sniffUrlHost(tab.url) }, tab.url),
                    )
                }
                BrowserSession.saveBookmarks()
                bookmarkDialogTitle = null
                browserToast(if (bookmarkDialogIsNew) "已收藏到书签" else "书签已保存")
            },
            onDelete = if (bookmarkDialogIsNew) {
                null
            } else {
                {
                    BrowserSession.bookmarks.removeAll { it.url == tab.url }
                    BrowserSession.saveBookmarks()
                    bookmarkDialogTitle = null
                    browserToast("已取消收藏")
                }
            },
            onDismiss = { bookmarkDialogTitle = null },
        )
    }

    // 网页触发下载的确认
    BrowserSession.pendingDownload?.let { pending ->
        BrowserDownloadConfirmDialog(
            pending = pending,
            onConfirm = { saveToVault ->
                BrowserSession.pendingDownload = null
                onAddDownloadTasks(
                    listOf(pending.task.copy(saveToVault = saveToVault))
                )
            },
            onDismiss = { BrowserSession.pendingDownload = null },
        )
    }

    // 网页弹窗（alert / confirm / prompt）
    BrowserSession.jsDialog?.let { dialog ->
        var promptText by remember(dialog) { mutableStateOf(dialog.defaultValue) }
        AlertDialog(
            onDismissRequest = {
                BrowserSession.jsDialog = null
                runCatching { dialog.result?.cancel() }
                runCatching { dialog.promptResult?.cancel() }
            },
            title = { Text(sniffUrlHost(tab.url).ifEmpty { "网页提示" }) },
            text = {
                Column {
                    Text(dialog.message)
                    if (dialog.type == "prompt") {
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = promptText,
                            onValueChange = { promptText = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    BrowserSession.jsDialog = null
                    runCatching {
                        if (dialog.type == "prompt") {
                            dialog.promptResult?.confirm(promptText)
                        } else {
                            dialog.result?.confirm()
                        }
                    }
                }) { Text("确定") }
            },
            dismissButton = {
                if (dialog.type != "alert") {
                    TextButton(onClick = {
                        BrowserSession.jsDialog = null
                        runCatching { dialog.result?.cancel() }
                        runCatching { dialog.promptResult?.cancel() }
                    }) { Text("取消") }
                }
            },
        )
    }

    // 长按图片/链接
    BrowserSession.longPress?.let { longPress ->
        BrowserLongPressSheet(
            longPress = longPress,
            onDismiss = { BrowserSession.longPress = null },
            onOpenNewTab = {
                BrowserSession.longPress = null
                BrowserSession.newTab(incognito = tab.incognito, url = longPress.url)
            },
            onCopy = {
                BrowserSession.longPress = null
                clipboard.setText(AnnotatedString(longPress.url))
                browserToast("链接已复制")
            },
            onDownload = {
                BrowserSession.longPress = null
                val kind = classifySniffUrl(longPress.url)
                    ?: if (longPress.isImage) SniffKind.IMAGE else SniffKind.FILE
                val item = SniffItem(
                    url = longPress.url,
                    kind = kind,
                    qualityHint = sniffQualityHint(longPress.url),
                    fileName = sniffFileName(longPress.url, kind),
                    pageUrl = tab.url,
                    referer = tab.url,
                )
                downloadSniff(listOf(item), saveToVault = false)
            },
        )
    }
}

// ---- 标签列表 / 书签历史 / 长按菜单 / 各种弹窗 ----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserTabsSheet(activeTabId: String, onDismiss: () -> Unit) {
    var showCloseAllConfirm by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "标签页 ${BrowserSession.tabs.size} 个",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    BrowserSession.newTab()
                    onDismiss()
                }) { Text("新标签") }
                TextButton(onClick = {
                    BrowserSession.newTab(incognito = true)
                    onDismiss()
                }) { Text("无痕") }
            }
            Spacer(Modifier.height(8.dp))
            LazyColumn(
                Modifier.heightIn(max = 460.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(BrowserSession.tabs.toList(), key = { it.id }) { item ->
                    val isActive = item.id == activeTabId
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = if (isActive) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        contentColor = if (isActive) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    BrowserSession.activate(item)
                                    onDismiss()
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 站点首字母圆标，一眼分清哪个标签是哪个站
                            Surface(
                                modifier = Modifier.size(40.dp),
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface,
                                contentColor = MaterialTheme.colorScheme.primary,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (item.incognito) {
                                        Icon(
                                            AppIcons.EyeOff,
                                            contentDescription = "无痕标签",
                                            modifier = Modifier.size(20.dp),
                                        )
                                    } else {
                                        Text(
                                            sniffUrlHost(item.url)
                                                .firstOrNull()?.uppercase()
                                                ?: "新",
                                            style = MaterialTheme.typography
                                                .titleMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.title,
                                    style = MaterialTheme.typography.bodyLarge
                                        .copy(
                                            fontWeight = if (isActive) {
                                                FontWeight.SemiBold
                                            } else {
                                                FontWeight.Normal
                                            },
                                        ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    when {
                                        item.url.isEmpty() -> "空白页"
                                        item.incognito ->
                                            "无痕 · ${browserDisplayUrl(item.url)}"
                                        else -> browserDisplayUrl(item.url)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (item.sniffItems.isNotEmpty()) {
                                Badge(
                                    containerColor =
                                        MaterialTheme.colorScheme.primary,
                                    contentColor =
                                        MaterialTheme.colorScheme.onPrimary,
                                ) { Text("${item.sniffItems.size}") }
                                Spacer(Modifier.width(4.dp))
                            }
                            IconButton(onClick = { BrowserSession.closeTab(item) }) {
                                Icon(
                                    AppIcons.Close,
                                    contentDescription = "关闭标签",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            if (BrowserSession.tabs.size > 1) {
                OutlinedButton(
                    onClick = { showCloseAllConfirm = true },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("关闭全部标签") }
                Spacer(Modifier.height(8.dp))
            }
            Spacer(Modifier.height(20.dp))
        }
    }
    if (showCloseAllConfirm) {
        AlertDialog(
            onDismissRequest = { showCloseAllConfirm = false },
            title = { Text("关闭全部标签？") },
            text = { Text("所有标签都会关掉，打开一个全新的。书签和历史不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    showCloseAllConfirm = false
                    BrowserSession.closeAllTabs()
                    onDismiss()
                }) { Text("全部关闭") }
            },
            dismissButton = {
                TextButton(onClick = { showCloseAllConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun BrowserBookmarksHistorySheet(
    mode: Int,
    onModeChange: (Int) -> Unit,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var query by remember { mutableStateOf("") }
    var longPressedBookmark by remember { mutableStateOf<BrowserBookmark?>(null) }
    var editingBookmark by remember { mutableStateOf<BrowserBookmark?>(null) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppChip(
                    selected = mode == 0,
                    onClick = { onModeChange(0) },
                    label = "书签 ${BrowserSession.bookmarks.size}",
                )
                AppChip(
                    selected = mode == 1,
                    onClick = { onModeChange(1) },
                    label = "历史 ${BrowserSession.history.size}",
                )
                Spacer(Modifier.weight(1f))
                if (mode == 1 && BrowserSession.history.isNotEmpty()) {
                    TextButton(onClick = { showClearHistoryConfirm = true }) {
                        Text("清空")
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(if (mode == 0) "搜书签" else "搜历史记录")
                },
                leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(AppIcons.Close, contentDescription = "清空搜索")
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
            Spacer(Modifier.height(8.dp))

            if (mode == 0) {
                val rows = BrowserSession.bookmarks.filter {
                    browserEntryMatches(it.title, it.url, query)
                }
                if (rows.isEmpty()) {
                    Text(
                        if (query.isBlank()) {
                            "还没有书签，点底栏的书签图标就能收藏当前页。"
                        } else {
                            "没有搜到这样的书签。"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp),
                    )
                } else {
                    LazyColumn(
                        Modifier.heightIn(max = 440.dp),
                        contentPadding = PaddingValues(bottom = 12.dp),
                    ) {
                        items(rows.withIndex().toList(), key = { it.index }) { (_, bookmark) ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .combinedClickable(
                                        onClick = { onOpen(bookmark.url) },
                                        onLongClick = {
                                            longPressedBookmark = bookmark
                                        },
                                    )
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    AppIcons.Bookmark,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        bookmark.title
                                            .ifBlank { sniffUrlHost(bookmark.url) },
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        browserDisplayUrl(bookmark.url),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(onClick = {
                                    BrowserSession.bookmarks.remove(bookmark)
                                    BrowserSession.saveBookmarks()
                                }) {
                                    Icon(
                                        AppIcons.Trash,
                                        contentDescription = "删除书签",
                                        tint = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                val filtered = BrowserSession.history.filter {
                    browserEntryMatches(it.title, it.url, query)
                }
                val groups = groupBrowserHistory(
                    filtered, System.currentTimeMillis(),
                )
                if (groups.isEmpty()) {
                    Text(
                        if (query.isBlank()) {
                            "还没有历史记录。"
                        } else {
                            "没有搜到这样的历史记录。"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp),
                    )
                } else {
                    LazyColumn(
                        Modifier.heightIn(max = 440.dp),
                        contentPadding = PaddingValues(bottom = 12.dp),
                    ) {
                        groups.forEach { group ->
                            item(key = "group-${group.label}") {
                                Text(
                                    group.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(
                                        top = 12.dp, bottom = 4.dp,
                                    ),
                                )
                            }
                            items(group.entries.withIndex().toList(), key = { "${group.label}-${it.index}" }) { (_, entry) ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { onOpen(entry.url) }
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        AppIcons.History,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            entry.title
                                                .ifBlank { sniffUrlHost(entry.url) },
                                            style = MaterialTheme.typography
                                                .bodyLarge,
                                            color = MaterialTheme.colorScheme
                                                .onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            browserDisplayUrl(entry.url),
                                            style = MaterialTheme.typography
                                                .bodySmall,
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(onClick = {
                                        BrowserSession.history.remove(entry)
                                        BrowserSession.saveHistory()
                                    }) {
                                        Icon(
                                            AppIcons.Trash,
                                            contentDescription = "删除这条历史",
                                            tint = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    // 长按书签菜单
    longPressedBookmark?.let { bookmark ->
        AlertDialog(
            onDismissRequest = { longPressedBookmark = null },
            title = {
                Text(
                    bookmark.title.ifBlank { sniffUrlHost(bookmark.url) },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column {
                    Text(
                        browserDisplayUrl(bookmark.url),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    BrowserSheetActionRow(AppIcons.Globe, "打开") {
                        longPressedBookmark = null
                        onOpen(bookmark.url)
                    }
                    BrowserSheetActionRow(AppIcons.Bookmark, "改标题") {
                        longPressedBookmark = null
                        editingBookmark = bookmark
                    }
                    BrowserSheetActionRow(BrowserIcons.Copy, "复制链接") {
                        longPressedBookmark = null
                        clipboard.setText(AnnotatedString(bookmark.url))
                        browserToast("链接已复制")
                    }
                    BrowserSheetActionRow(AppIcons.Trash, "删除书签") {
                        longPressedBookmark = null
                        BrowserSession.bookmarks.remove(bookmark)
                        BrowserSession.saveBookmarks()
                        browserToast("已删除书签")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { longPressedBookmark = null }) {
                    Text("关闭")
                }
            },
        )
    }

    editingBookmark?.let { bookmark ->
        BrowserBookmarkEditDialog(
            initialTitle = bookmark.title,
            url = bookmark.url,
            isNew = false,
            onSave = { title ->
                val index = BrowserSession.bookmarks.indexOf(bookmark)
                if (index >= 0) {
                    BrowserSession.bookmarks[index] = BrowserBookmark(
                        title.ifBlank { sniffUrlHost(bookmark.url) },
                        bookmark.url,
                    )
                    BrowserSession.saveBookmarks()
                }
                editingBookmark = null
            },
            onDelete = {
                BrowserSession.bookmarks.remove(bookmark)
                BrowserSession.saveBookmarks()
                editingBookmark = null
            },
            onDismiss = { editingBookmark = null },
        )
    }

    if (showClearHistoryConfirm) {
        AlertDialog(
            onDismissRequest = { showClearHistoryConfirm = false },
            title = { Text("清空历史记录？") },
            text = { Text("所有历史记录都会删掉，书签不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    showClearHistoryConfirm = false
                    clearBrowserHistory()
                    browserToast("历史已清空")
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun BrowserSheetActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(14.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserLongPressSheet(
    longPress: BrowserLongPress,
    onDismiss: () -> Unit,
    onOpenNewTab: () -> Unit,
    onCopy: () -> Unit,
    onDownload: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text(
                if (longPress.isImage) "图片" else "链接",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                longPress.url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            BrowserSheetActionRow(AppIcons.TabsIcon, "在新标签打开", onOpenNewTab)
            BrowserSheetActionRow(BrowserIcons.Copy, "复制链接", onCopy)
            BrowserSheetActionRow(
                AppIcons.Download,
                if (longPress.isImage) "下载图片" else "下载链接指向的文件",
                onDownload,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun BrowserBookmarkEditDialog(
    initialTitle: String,
    url: String,
    isNew: Boolean,
    onSave: (String) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var title by remember(initialTitle, url) { mutableStateOf(initialTitle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "添加到书签" else "编辑书签") },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("标题") },
                    singleLine = true,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    browserDisplayUrl(url),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title.trim()) }) {
                Text(if (isNew) "收藏" else "保存")
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("删除书签") }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

@Composable
private fun BrowserDownloadConfirmDialog(
    pending: BrowserPendingDownload,
    onConfirm: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var saveToVault by remember(pending) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("下载这个文件？") },
        text = {
            Column {
                Text(
                    pending.fileName,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    listOf(
                        pending.host,
                        if (pending.sizeBytes > 0) {
                            formatSize(pending.sizeBytes)
                        } else {
                            "大小未知"
                        },
                    ).filter { it.isNotEmpty() }.joinToString("  ·  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        AppIcons.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "下完存入隐私空间",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = saveToVault,
                        onCheckedChange = { saveToVault = it },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(saveToVault) }) { Text("下载") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun BrowserZoomDialog(
    textZoom: Int,
    gestureZoom: Boolean,
    onTextZoom: (Int) -> Unit,
    onGestureZoom: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("页面缩放") },
        text = {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onTextZoom(stepBrowserTextZoom(textZoom, -1)) },
                        enabled = textZoom > BROWSER_TEXT_ZOOM_MIN,
                        contentPadding = PaddingValues(
                            horizontal = 14.dp, vertical = 8.dp,
                        ),
                    ) { Text("缩小", maxLines = 1, softWrap = false) }
                    Text(
                        "$textZoom%",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = { onTextZoom(stepBrowserTextZoom(textZoom, 1)) },
                        enabled = textZoom < BROWSER_TEXT_ZOOM_MAX,
                        contentPadding = PaddingValues(
                            horizontal = 14.dp, vertical = 8.dp,
                        ),
                    ) { Text("放大", maxLines = 1, softWrap = false) }
                }
                Slider(
                    value = textZoom.toFloat(),
                    onValueChange = { onTextZoom(it.toInt()) },
                    valueRange = BROWSER_TEXT_ZOOM_MIN.toFloat()..
                        BROWSER_TEXT_ZOOM_MAX.toFloat(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(80, 100, 120, 150).forEach { preset ->
                        AppChip(
                            selected = textZoom == preset,
                            onClick = { onTextZoom(preset) },
                            label = "$preset%",
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                BrowserSwitchRow(
                    title = "手势缩放",
                    subtitle = "双指捏合放大或缩小页面",
                    checked = gestureZoom,
                    onCheckedChange = onGestureZoom,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        },
    )
}

// ---- 清除数据（历史 / 缓存 / 登录状态分开清）----

private fun clearBrowserHistory() {
    BrowserSession.history.clear()
    BrowserSession.saveHistory()
}

private fun clearBrowserLogin() {
    runCatching {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }
    runCatching { WebStorage.getInstance().deleteAllData() }
    BrowserSession.tabs.forEach { tab ->
        runCatching { tab.webView?.clearFormData() }
    }
}

private fun clearBrowserCache(context: Context) {
    var cleared = false
    BrowserSession.tabs.forEach { tab ->
        tab.webView?.let { webView ->
            runCatching { webView.clearCache(true) }
            cleared = true
        }
    }
    if (!cleared) {
        // 还没打开过网页时，用一个临时 WebView 清全局缓存
        runCatching {
            val temp = WebView(context.applicationContext)
            temp.clearCache(true)
            temp.destroy()
        }
    }
}

private fun clearBrowserData(context: Context) {
    clearBrowserHistory()
    clearBrowserLogin()
    clearBrowserCache(context)
    BrowserSession.tabs.forEach { tab ->
        runCatching { tab.webView?.clearHistory() }
    }
}
// ---- 起始页 ----

@Composable
private fun BrowserStartPage(incognito: Boolean, onOpen: (String) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 28.dp, bottom = 40.dp),
    ) {
        Surface(
            modifier = Modifier.size(72.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    if (incognito) AppIcons.EyeOff else AppIcons.Globe,
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            if (incognito) "无痕模式" else "随播浏览器",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (incognito) {
                "这个标签不记历史，关掉时会清掉临时登录状态。" +
                    "想搜索时点下面用${BrowserSession.engine.label}搜索，" +
                    "或在上面输入网址。"
            } else {
                "在上面输入网址或搜索。页面里的视频、音乐、图片，" +
                    "点底下的「嗅探资源」就能下载。"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        // 只放当前选的搜索引擎一个入口，不把百度/Bing/Google 全摆出来
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        onOpen(browserSearchEngineHomeUrl(BrowserSession.engine))
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Search, contentDescription = null)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "用${BrowserSession.engine.label}搜索",
                        style = MaterialTheme.typography.bodyLarge
                            .copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        sniffUrlHost(
                            browserSearchEngineHomeUrl(BrowserSession.engine)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Icon(AppIcons.ChevronRight, contentDescription = null)
            }
        }
        if (BrowserSession.bookmarks.isNotEmpty()) {
            Spacer(Modifier.height(24.dp))
            Text(
                "书签",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(10.dp))
            BrowserSession.bookmarks.take(12).forEach { bookmark ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onOpen(bookmark.url) }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        AppIcons.Bookmark,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            bookmark.title.ifBlank { sniffUrlHost(bookmark.url) },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            sniffUrlHost(bookmark.url),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (!incognito && BrowserSession.history.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            Text(
                "最近看过",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(10.dp))
            BrowserSession.history.take(8).forEach { entry ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onOpen(entry.url) }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        AppIcons.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            entry.title.ifBlank { sniffUrlHost(entry.url) },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            sniffUrlHost(entry.url),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

// ---- demo 假浏览器（截图检查用，不联网、不建 WebView）----

@Composable
private fun DemoBrowser(
    sniffSheetInitiallyOpen: Boolean,
    onOpenDownloads: () -> Unit,
    onClose: () -> Unit,
) {
    val items = remember { demoSniffItems() }
    var showSniff by remember { mutableStateOf(sniffSheetInitiallyOpen) }
    var menuOpen by remember { mutableStateOf(false) }
    var demoDesktop by remember { mutableStateOf(false) }
    var demoAdBlock by remember { mutableStateOf(true) }
    BackHandler {
        when {
            showSniff -> showSniff = false
            menuOpen -> menuOpen = false
            else -> onClose()
        }
    }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Column(Modifier.fillMaxSize()) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = {}) {
                        Icon(AppIcons.ArrowBack, contentDescription = "后退")
                    }
                    IconButton(onClick = {}, enabled = false) {
                        Icon(BrowserIcons.ArrowForward, contentDescription = "前进")
                    }
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        Column(
                            Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text(
                                "示例视频页面",
                                style = MaterialTheme.typography.bodyMedium
                                    .copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    AppIcons.Lock,
                                    contentDescription = "连接安全",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "example.com/video/movie",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    IconButton(onClick = {}) {
                        Icon(AppIcons.Refresh, contentDescription = "刷新页面")
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(3.dp))
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                Box {
                    Image(
                        bitmap = remember {
                            demoThumbBitmap(0xFF1B6EF3.toInt(), 0xFF0A2E66.toInt())
                        }.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().height(220.dp),
                        contentScale = ContentScale.Crop,
                    )
                    Surface(
                        modifier = Modifier.size(64.dp).align(Alignment.Center),
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.45f),
                        contentColor = Color.White,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                AppIcons.Play,
                                contentDescription = null,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    }
                }
                Column(
                    Modifier.padding(horizontal = 20.dp)
                        .padding(top = 20.dp, bottom = 40.dp),
                ) {
                    Text(
                        "示例视频页面",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "这是一个演示页面。真实使用时这里是网页内容，页面里的视频、" +
                            "音乐和图片会被嗅探出来，点底下的按钮就能下载。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(20.dp))
                    repeat(4) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().height(14.dp),
                            shape = RoundedCornerShape(7.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {}
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = {}) {
                        Icon(
                            BrowserIcons.Home,
                            contentDescription = "主页",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(onClick = {}) {
                        Icon(
                            AppIcons.Bookmark,
                            contentDescription = "已收藏",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { showSniff = true },
                        modifier = Modifier.widthIn(max = 190.dp)
                            .padding(horizontal = 4.dp),
                        contentPadding = PaddingValues(
                            horizontal = 14.dp,
                            vertical = 10.dp,
                        ),
                    ) {
                        Icon(
                            AppIcons.Radar,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("嗅探到 ${items.size} 个", maxLines = 1)
                    }
                    IconButton(onClick = {}) {
                        BadgedBox(
                            badge = {
                                Badge(
                                    containerColor =
                                        MaterialTheme.colorScheme.primary,
                                    contentColor =
                                        MaterialTheme.colorScheme.onPrimary,
                                ) { Text("2") }
                            },
                        ) {
                            Icon(
                                AppIcons.TabsIcon,
                                contentDescription = "标签页，共 2 个",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                AppIcons.MoreVert,
                                contentDescription = "更多浏览器功能",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("新标签页") },
                                leadingIcon = { Icon(AppIcons.Add, null) },
                                onClick = { menuOpen = false },
                            )
                            DropdownMenuItem(
                                text = { Text("新无痕标签") },
                                leadingIcon = { Icon(AppIcons.EyeOff, null) },
                                onClick = { menuOpen = false },
                            )
                            DropdownMenuItem(
                                text = { Text("书签") },
                                leadingIcon = { Icon(AppIcons.Bookmark, null) },
                                onClick = { menuOpen = false },
                            )
                            DropdownMenuItem(
                                text = { Text("历史记录") },
                                leadingIcon = { Icon(AppIcons.History, null) },
                                onClick = { menuOpen = false },
                            )
                            DropdownMenuItem(
                                text = { Text("下载列表") },
                                leadingIcon = { Icon(AppIcons.Download, null) },
                                onClick = {
                                    menuOpen = false
                                    onOpenDownloads()
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("查找页内文字") },
                                leadingIcon = { Icon(BrowserIcons.FindInPage, null) },
                                onClick = { menuOpen = false },
                            )
                            DropdownMenuItem(
                                text = { Text("电脑版网页") },
                                leadingIcon = { Icon(BrowserIcons.Monitor, null) },
                                trailingIcon = {
                                    Switch(
                                        checked = demoDesktop,
                                        onCheckedChange = null,
                                    )
                                },
                                onClick = { demoDesktop = !demoDesktop },
                            )
                            DropdownMenuItem(
                                text = { Text("拦截广告和弹窗") },
                                leadingIcon = { Icon(AppIcons.Shield, null) },
                                trailingIcon = {
                                    Switch(
                                        checked = demoAdBlock,
                                        onCheckedChange = null,
                                    )
                                },
                                onClick = { demoAdBlock = !demoAdBlock },
                            )
                            DropdownMenuItem(
                                text = { Text("页面缩放 100%") },
                                leadingIcon = { Icon(BrowserIcons.TextSize, null) },
                                onClick = { menuOpen = false },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("浏览器设置") },
                                leadingIcon = { Icon(AppIcons.Settings, null) },
                                onClick = { menuOpen = false },
                            )
                            DropdownMenuItem(
                                text = { Text("关闭浏览器") },
                                leadingIcon = { Icon(AppIcons.Close, null) },
                                onClick = {
                                    menuOpen = false
                                    onClose()
                                },
                            )
                        }
                    }
                }
            }
        }
        if (showSniff) {
            // demo 时直接铺在底部，保证截图能拍到展开的列表
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shadowElevation = 8.dp,
                ) {
                    Column(
                        Modifier.navigationBarsPadding().padding(top = 16.dp)
                    ) {
                        SniffSheetContent(
                            items = items,
                            sizes = emptyMap(),
                            onDownload = { _, _ -> },
                            onDownloadAll = { _, _ -> },
                            onRescan = {},
                            onOpenDownloads = onOpenDownloads,
                        )
                    }
                }
            }
        }
    }
}

// ---- 设置「浏览器与脚本」组 ----

@Composable
private fun BrowserSettingCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) { content() }
    }
}

/** 一行设置：左边标签，右边小 chip（不够宽自动换行）。 */
@Composable
private fun BrowserLabelRow(label: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(82.dp),
        )
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { content() }
    }
}

@Composable
private fun BrowserSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    // subtitle 不再显示：说明小字全删，标题本身说清
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 可点开收起的一行（「更多」「油猴脚本」共用）。 */
@Composable
private fun BrowserFoldRow(
    label: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable { onToggle() }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Icon(
            AppIcons.ChevronRight,
            contentDescription = if (expanded) "收起" else "展开",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp).rotate(if (expanded) 90f else 0f),
        )
    }
}

/** 清除数据确认的种类。 */
private enum class BrowserClearKind(
    val title: String,
    val message: String,
    val doneToast: String,
) {
    HISTORY(
        "清除历史记录？",
        "所有历史记录都会删掉。书签、登录状态不受影响。",
        "历史已清除",
    ),
    CACHE(
        "清除网页缓存？",
        "网页的临时文件会删掉，下次打开网页会重新加载。登录状态不受影响。",
        "缓存已清除",
    ),
    LOGIN(
        "清除登录状态？",
        "登录过的网站都要重新登录。书签和历史不受影响。",
        "登录状态已清除",
    ),
}

@Composable
fun BrowserScriptsSettingsGroup(demo: Boolean, onExpectExternalUi: (Boolean) -> Unit) {
    val context = LocalContext.current
    if (!demo) BrowserSession.ensureLoaded(context)
    // 真实模式直接读 BrowserSession，不另存一份：这里改了搜索引擎/缩放，
    // 浏览器那边马上就是新的；在浏览器菜单里改了，回来这里看到的也是新的。
    // 文字缩放还会由 BrowserTab 同步回 Store.settings.browserTextZoom。
    // demo 才用本地假状态。
    var demoEngine by remember { mutableStateOf(BrowserSearchEngine.BAIDU) }
    var demoAdBlock by remember { mutableStateOf(true) }
    var demoDesktopDefault by remember { mutableStateOf(false) }
    var demoTextZoom by remember { mutableIntStateOf(100) }
    var demoGestureZoom by remember { mutableStateOf(true) }
    val engine = if (demo) demoEngine else BrowserSession.engine
    val adBlock = if (demo) demoAdBlock else BrowserSession.adBlock
    val desktopDefault =
        if (demo) demoDesktopDefault else BrowserSession.desktopDefault
    val textZoom = if (demo) demoTextZoom else BrowserSession.textZoom
    val gestureZoom = if (demo) demoGestureZoom else BrowserSession.gestureZoom
    var clearKind by remember { mutableStateOf<BrowserClearKind?>(null) }
    var zoomOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var scriptsOpen by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BrowserSettingCard {
            BrowserLabelRow("搜索引擎") {
                BrowserSearchEngine.entries.forEach { option ->
                    AppChip(
                        selected = engine == option,
                        onClick = {
                            if (demo) {
                                demoEngine = option
                            } else {
                                BrowserSession.engine = option
                                BrowserSession.saveSettings()
                            }
                        },
                        label = option.label,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            BrowserSwitchRow(
                title = "拦截广告和弹窗",
                subtitle = "",
                checked = adBlock,
                onCheckedChange = { on ->
                    if (demo) {
                        demoAdBlock = on
                    } else {
                        BrowserSession.adBlock = on
                        BrowserSession.saveSettings()
                    }
                },
            )
            BrowserSwitchRow(
                title = "新标签默认电脑版",
                subtitle = "",
                checked = desktopDefault,
                onCheckedChange = { on ->
                    if (demo) {
                        demoDesktopDefault = on
                    } else {
                        BrowserSession.desktopDefault = on
                        BrowserSession.saveSettings()
                    }
                },
            )
            BrowserSwitchRow(
                title = "手势缩放",
                subtitle = "",
                checked = gestureZoom,
                onCheckedChange = { on ->
                    if (demo) {
                        demoGestureZoom = on
                    } else {
                        BrowserSession.updateGestureZoom(on)
                    }
                },
            )
            Row(
                Modifier.fillMaxWidth().clickable { zoomOpen = !zoomOpen }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "页面文字大小",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.width(82.dp),
                )
                Text(
                    "$textZoom%",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = if (zoomOpen) "收起" else "展开",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                        .rotate(if (zoomOpen) 90f else 0f),
                )
            }
            if (zoomOpen) {
                Slider(
                    value = textZoom.toFloat(),
                    onValueChange = { value ->
                        if (demo) {
                            demoTextZoom = clampBrowserTextZoom(value.toInt())
                        } else {
                            BrowserSession.updateTextZoom(value.toInt())
                        }
                    },
                    valueRange = BROWSER_TEXT_ZOOM_MIN.toFloat()..
                        BROWSER_TEXT_ZOOM_MAX.toFloat(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(80, 100, 120, 150).forEach { preset ->
                        AppChip(
                            selected = textZoom == preset,
                            onClick = {
                                if (demo) {
                                    demoTextZoom = preset
                                } else {
                                    BrowserSession.updateTextZoom(preset)
                                }
                            },
                            label = "$preset%",
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            BrowserFoldRow("更多", moreOpen) { moreOpen = !moreOpen }
            if (moreOpen) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "清除数据",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.width(82.dp),
                    )
                    OutlinedButton(
                        onClick = { clearKind = BrowserClearKind.HISTORY },
                        modifier = Modifier.weight(1f).height(40.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text("历史", maxLines = 1, softWrap = false) }
                    OutlinedButton(
                        onClick = { clearKind = BrowserClearKind.CACHE },
                        modifier = Modifier.weight(1f).height(40.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text("缓存", maxLines = 1, softWrap = false) }
                    OutlinedButton(
                        onClick = { clearKind = BrowserClearKind.LOGIN },
                        modifier = Modifier.weight(1f).height(40.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text("登录", maxLines = 1, softWrap = false) }
                }
            }
        }

        // 脚本区本体在 Scripts.kt，这里只负责折叠收纳，默认不摊开
        BrowserSettingCard {
            BrowserFoldRow("油猴脚本", scriptsOpen) { scriptsOpen = !scriptsOpen }
        }
        if (scriptsOpen) {
            ScriptManagerSection(demo = demo, onExpectExternalUi = onExpectExternalUi)
        }
        Spacer(Modifier.height(24.dp))
    }

    clearKind?.let { kind ->
        AlertDialog(
            onDismissRequest = { clearKind = null },
            title = { Text(kind.title) },
            text = { Text(kind.message) },
            confirmButton = {
                TextButton(onClick = {
                    clearKind = null
                    if (!demo) {
                        when (kind) {
                            BrowserClearKind.HISTORY -> clearBrowserHistory()
                            BrowserClearKind.CACHE -> clearBrowserCache(context)
                            BrowserClearKind.LOGIN -> clearBrowserLogin()
                        }
                    }
                    Toast.makeText(
                        context, kind.doneToast, Toast.LENGTH_SHORT,
                    ).show()
                }) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { clearKind = null }) { Text("取消") }
            },
        )
    }
}
