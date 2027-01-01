package app.shipinbofangqi.player

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 油猴脚本支持：元数据解析、@match/@include/@exclude 匹配、导入管理、
 * 页面上下文注入 + GM_* 原生桥（跨域请求、下载、存值等）。
 *
 * 注入方式：脚本和一层 GM 垫片一起包在一个函数里，用 evaluateJavascript
 * 在页面上下文执行，所以 unsafeWindow 就是 window，脚本能拿到页面自己的
 * 变量（比如播放器对象）。原生桥对象 __SuiboGM 带随机令牌校验，
 * 网页自己的 JS 猜不到令牌，调不动桥（脚本代码本身在页面上下文里，
 * 这是油猴的固有形态，只导入可信脚本）。
 */

// ---- 元数据解析（纯逻辑）----

data class UserScriptMeta(
    val name: String,
    val namespace: String = "",
    val version: String = "",
    val description: String = "",
    val matches: List<String> = emptyList(),
    val includes: List<String> = emptyList(),
    val excludes: List<String> = emptyList(),
    val grants: List<String> = emptyList(),
    val runAt: String = "",
    val downloadUrl: String = "",
    val updateUrl: String = "",
    val author: String = "",
) {
    /** 联网更新用的地址：优先 @updateURL，没有就用 @downloadURL。 */
    val effectiveUpdateUrl: String get() = updateUrl.ifEmpty { downloadUrl }
}

/** 解析 ==UserScript== 头。没有这个头、或没有 @name，返回 null。 */
fun parseUserScriptMeta(code: String): UserScriptMeta? {
    val start = code.indexOf("==UserScript==")
    if (start < 0) return null
    val end = code.indexOf("==/UserScript==", start)
    if (end < 0) return null
    val block = code.substring(start, end)
    var name = ""
    var namespace = ""
    var version = ""
    var description = ""
    var runAt = ""
    var downloadUrl = ""
    var updateUrl = ""
    var author = ""
    val matches = mutableListOf<String>()
    val includes = mutableListOf<String>()
    val excludes = mutableListOf<String>()
    val grants = mutableListOf<String>()
    val lineRegex = Regex("^\\s*//\\s*@([\\w-]+)(?::[\\w-]+)?\\s+(.*?)\\s*$")
    for (line in block.lineSequence()) {
        val m = lineRegex.find(line) ?: continue
        val key = m.groupValues[1].lowercase()
        val value = m.groupValues[2].trim()
        if (value.isEmpty()) continue
        when (key) {
            "name" -> if (name.isEmpty()) name = value
            "namespace" -> namespace = value
            "version" -> version = value
            "description" -> if (description.isEmpty()) description = value
            "match" -> matches += value
            "include" -> includes += value
            "exclude", "exclude-match" -> excludes += value
            "grant" -> grants += value
            "run-at" -> runAt = value.lowercase()
            "downloadurl" -> if (downloadUrl.isEmpty()) downloadUrl = value
            "updateurl" -> if (updateUrl.isEmpty()) updateUrl = value
            "author" -> if (author.isEmpty()) author = value
        }
    }
    if (name.isEmpty()) return null
    return UserScriptMeta(
        name = name,
        namespace = namespace,
        version = version,
        description = description,
        matches = matches,
        includes = includes,
        excludes = excludes,
        grants = grants,
        runAt = runAt,
        downloadUrl = downloadUrl,
        updateUrl = updateUrl,
        author = author,
    )
}

// ---- 匹配规则（纯逻辑）----

/** Chrome 风格 match pattern：scheme://host/path，* 通配；也认 <all_urls>。 */
fun matchPatternMatches(pattern: String, url: String): Boolean {
    val p = pattern.trim()
    if (p == "<all_urls>") {
        return url.startsWith("http://", true) || url.startsWith("https://", true)
    }
    val schemeEnd = p.indexOf("://")
    if (schemeEnd <= 0) return false
    val patternScheme = p.substring(0, schemeEnd).lowercase()
    val rest = p.substring(schemeEnd + 3)
    val slash = rest.indexOf('/')
    val patternHost = (if (slash >= 0) rest.substring(0, slash) else rest).lowercase()
    val patternPath = if (slash >= 0) rest.substring(slash) else "/*"

    val urlScheme = url.substringBefore("://", "").lowercase()
    if (urlScheme.isEmpty()) return false
    val schemeOk = when (patternScheme) {
        "*" -> urlScheme == "http" || urlScheme == "https"
        else -> patternScheme == urlScheme
    }
    if (!schemeOk) return false

    val urlHost = sniffUrlHost(url)
    val hostOk = when {
        patternHost == "*" -> true
        patternHost.startsWith("*.") -> {
            val domain = patternHost.substring(2)
            urlHost == domain || urlHost.endsWith(".$domain")
        }
        else -> patternHost == urlHost
    }
    if (!hostOk) return false

    val afterScheme = url.substringAfter("://", "")
    val pathStart = afterScheme.indexOf('/')
    var urlPath = if (pathStart >= 0) afterScheme.substring(pathStart) else "/"
    urlPath = urlPath.substringBefore('#')
    return globToRegex(patternPath).matches(urlPath)
}

/** @include 的 glob：* 通配；/正则/ 形式按正则；不带 :// 的按子串 glob 理解。 */
fun includeGlobMatches(glob: String, url: String): Boolean {
    val g = glob.trim()
    if (g.isEmpty()) return false
    if (g == "*") return true
    if (g.length >= 2 && g.startsWith("/") && g.endsWith("/")) {
        return runCatching { Regex(g.substring(1, g.length - 1)).containsMatchIn(url) }
            .getOrDefault(false)
    }
    if (g.contains("://")) {
        // 既可能是 match pattern 写法，也可能是整串 glob，两个都试
        return matchPatternMatches(g, url) || globToRegex(g).matches(url)
    }
    return globToRegex(g).containsMatchIn(url)
}

private fun globToRegex(glob: String): Regex {
    val sb = StringBuilder()
    for (c in glob) {
        when (c) {
            '*' -> sb.append(".*")
            '.', '+', '?', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' ->
                sb.append('\\').append(c)
            else -> sb.append(c)
        }
    }
    return Regex(sb.toString(), RegexOption.IGNORE_CASE)
}

/**
 * 脚本在不在这个网址上跑：@exclude 优先；
 * 有 @match/@include 就按它们匹配；一个都没写则所有网页都跑（和油猴一致）。
 */
fun scriptMatchesUrl(meta: UserScriptMeta, url: String): Boolean {
    if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
    if (meta.excludes.any { matchPatternMatches(it, url) || includeGlobMatches(it, url) }) {
        return false
    }
    if (meta.matches.isEmpty() && meta.includes.isEmpty()) return true
    if (meta.matches.any { matchPatternMatches(it, url) }) return true
    if (meta.includes.any { includeGlobMatches(it, url) }) return true
    return false
}

// ---- 脚本存储 ----

data class StoredScript(
    val id: String,
    val meta: UserScriptMeta,
    val code: String,
    val enabled: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
    /** 内置脚本：随 App 打包，只能开关，不能删。 */
    val builtin: Boolean = false,
)

/** 同一脚本的判定：同名+同命名空间（内置与导入/更新下载的是同一份）。 */
internal fun sameScriptIdentity(a: UserScriptMeta, b: UserScriptMeta): Boolean =
    a.name == b.name && a.namespace == b.namespace

/**
 * 列表里真正显示的脚本：已有同名导入/更新版时，内置那份不再单独露一条，
 * 只留一份（更新版），免得用户看到两个一样的。注入去重同理。
 */
internal fun visibleScripts(
    builtin: StoredScript?,
    user: List<StoredScript>,
): List<StoredScript> {
    val deduped = dedupeScripts(user)
    return if (builtin != null && deduped.none { sameScriptIdentity(it.meta, builtin.meta) }) {
        listOf(builtin) + deduped
    } else {
        deduped
    }
}

/** 同名重复合并成一条：保留最新版，开关取「任一开着就开」，不因更新变关。 */
internal fun dedupeScripts(list: List<StoredScript>): List<StoredScript> {
    val byIdentity = LinkedHashMap<Pair<String, String>, StoredScript>()
    for (script in list) {
        val key = script.meta.name to script.meta.namespace
        val old = byIdentity[key]
        byIdentity[key] = when {
            old == null -> script
            script.updatedAt >= old.updatedAt ->
                script.copy(enabled = script.enabled || old.enabled)
            else -> old.copy(enabled = old.enabled || script.enabled)
        }
    }
    return byIdentity.values.toList()
}

/** 内置 XVideos 下载脚本的固定 id（开关状态单独存，默认关）。 */
const val BUILTIN_XVIDEOS_SCRIPT_ID = "builtin-xvideos-downloader"
private const val BUILTIN_XVIDEOS_ASSET = "builtin/xvideos-downloader.user.js"

object ScriptStore {
    private const val PREFS = "userscripts"
    private const val KEY = "scripts_json"
    private const val VALUES_PREFS = "userscript_values"

    @Volatile
    private var cache: List<StoredScript>? = null

    @Volatile
    private var builtinCache: StoredScript? = null

    private const val BUILTIN_ENABLED_KEY = "builtin_xvideos_enabled"

    /**
     * 内置 XVideos 下载脚本（assets 里打包的那份）。默认关，
     * 开关状态单独存；读不到/解析不了返回 null，不影响用户脚本。
     */
    fun loadBuiltin(context: Context): StoredScript? {
        val app = context.applicationContext
        val enabled = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(BUILTIN_ENABLED_KEY, false)
        builtinCache?.let { return it.copy(enabled = enabled) }
        val code = runCatching {
            app.assets.open(BUILTIN_XVIDEOS_ASSET).use { input ->
                String(input.readBytes(), Charsets.UTF_8)
            }
        }.getOrNull() ?: return null
        val meta = parseUserScriptMeta(code) ?: return null
        val script = StoredScript(
            id = BUILTIN_XVIDEOS_SCRIPT_ID,
            meta = meta,
            code = code,
            enabled = enabled,
            builtin = true,
        )
        builtinCache = script
        return script
    }

    fun setBuiltinEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(BUILTIN_ENABLED_KEY, enabled).apply()
    }

    /**
     * 注入时真正要跑的脚本：用户脚本 + 开着的内置脚本。
     * 用户自己也导入了同一脚本（同名+同命名空间）且开着时，
     * 内置那份跳过，免得跑两遍。
     */
    fun loadForInjection(context: Context): List<StoredScript> {
        val user = load(context)
        val builtin = loadBuiltin(context)?.takeIf { it.enabled } ?: return user
        val duplicated = user.any {
            it.enabled && it.meta.name == builtin.meta.name &&
                it.meta.namespace == builtin.meta.namespace
        }
        return if (duplicated) user else user + builtin
    }

    @Synchronized
    fun load(context: Context): List<StoredScript> {
        cache?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, null)
        val list = if (raw.isNullOrEmpty()) {
            emptyList()
        } else {
            runCatching {
                val arr = JSONArray(raw)
                List(arr.length()) { i -> storedScriptFromJson(arr.getJSONObject(i)) }
            }.getOrDefault(emptyList())
        }
        val deduped = dedupeScripts(list)
        cache = deduped
        return deduped
    }

    @Synchronized
    fun save(context: Context, list: List<StoredScript>) {
        cache = list
        val arr = JSONArray()
        list.forEach { arr.put(storedScriptToJson(it)) }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    /** 导入：同名+同命名空间的旧脚本会被新版替换（保留开关状态和存的值）。返回新列表和是否替换了旧的。 */
    @Synchronized
    fun upsert(context: Context, meta: UserScriptMeta, code: String): Pair<List<StoredScript>, Boolean> {
        val current = load(context)
        val old = current.firstOrNull {
            it.meta.name == meta.name && it.meta.namespace == meta.namespace
        }
        val script = StoredScript(
            id = old?.id ?: UUID.randomUUID().toString(),
            meta = meta,
            code = code,
            enabled = old?.enabled ?: true,
        )
        val next = dedupeScripts(
            if (old != null) {
                current.map { if (it.id == old.id) script else it }
            } else {
                current + script
            }
        )
        save(context, next)
        return next to (old != null)
    }

    @Synchronized
    fun setEnabled(context: Context, id: String, enabled: Boolean): List<StoredScript> {
        if (id == BUILTIN_XVIDEOS_SCRIPT_ID) {
            setBuiltinEnabled(context, enabled)
            return load(context)
        }
        val next = load(context).map { if (it.id == id) it.copy(enabled = enabled) else it }
        save(context, next)
        return next
    }

    @Synchronized
    fun delete(context: Context, id: String): List<StoredScript> {
        // 内置脚本不能删，只能开关
        if (id == BUILTIN_XVIDEOS_SCRIPT_ID) return load(context)
        val next = load(context).filterNot { it.id == id }
        save(context, next)
        // 连脚本存的值一起清掉
        val prefs = context.applicationContext
            .getSharedPreferences(VALUES_PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith("$id\u0001") }.forEach { editor.remove(it) }
        editor.apply()
        return next
    }

    // GM_setValue 等：按脚本 id 分开存，值是 JSON 文本
    fun getValue(context: Context, scriptId: String, key: String): String? =
        context.applicationContext.getSharedPreferences(VALUES_PREFS, Context.MODE_PRIVATE)
            .getString("$scriptId\u0001$key", null)

    fun setValue(context: Context, scriptId: String, key: String, jsonValue: String) {
        context.applicationContext.getSharedPreferences(VALUES_PREFS, Context.MODE_PRIVATE)
            .edit().putString("$scriptId\u0001$key", jsonValue).apply()
    }

    fun deleteValue(context: Context, scriptId: String, key: String) {
        context.applicationContext.getSharedPreferences(VALUES_PREFS, Context.MODE_PRIVATE)
            .edit().remove("$scriptId\u0001$key").apply()
    }

    fun listValues(context: Context, scriptId: String): List<String> {
        val prefs = context.applicationContext
            .getSharedPreferences(VALUES_PREFS, Context.MODE_PRIVATE)
        val prefix = "$scriptId\u0001"
        return prefs.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
    }
}

private fun storedScriptToJson(s: StoredScript): JSONObject = JSONObject().apply {
    put("id", s.id)
    put("code", s.code)
    put("enabled", s.enabled)
    put("updatedAt", s.updatedAt)
    put("meta", JSONObject().apply {
        put("name", s.meta.name)
        put("namespace", s.meta.namespace)
        put("version", s.meta.version)
        put("description", s.meta.description)
        put("matches", JSONArray(s.meta.matches))
        put("includes", JSONArray(s.meta.includes))
        put("excludes", JSONArray(s.meta.excludes))
        put("grants", JSONArray(s.meta.grants))
        put("runAt", s.meta.runAt)
        put("downloadUrl", s.meta.downloadUrl)
        put("updateUrl", s.meta.updateUrl)
        put("author", s.meta.author)
    })
}

private fun storedScriptFromJson(o: JSONObject): StoredScript {
    val m = o.optJSONObject("meta") ?: JSONObject()
    fun strList(key: String): List<String> {
        val arr = m.optJSONArray(key) ?: return emptyList()
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotEmpty() }
    }
    return StoredScript(
        id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
        meta = UserScriptMeta(
            name = m.optString("name"),
            namespace = m.optString("namespace"),
            version = m.optString("version"),
            description = m.optString("description"),
            matches = strList("matches"),
            includes = strList("includes"),
            excludes = strList("excludes"),
            grants = strList("grants"),
            runAt = m.optString("runAt"),
            downloadUrl = m.optString("downloadUrl"),
            updateUrl = m.optString("updateUrl"),
            author = m.optString("author"),
        ),
        code = o.optString("code"),
        enabled = o.optBoolean("enabled", true),
        updatedAt = o.optLong("updatedAt"),
    )
}

// ---- GM 原生桥 ----

/**
 * 每个浏览器标签一个桥。网页 JS 只能通过注入垫片里的令牌调用；
 * 回调统一走 window.__suiboGmCb[cbId](类型, 结果对象)。
 *
 * GM_download 走本 App 的下载引擎（任务进下载列表），进度轮询回调给脚本，
 * abort 取消对应任务。
 */
class GmBridge(
    context: Context,
    private val token: String,
    webView: WebView,
) {
    private val appContext = context.applicationContext
    private val webViewRef = WeakReference(webView)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "gm-bridge").apply { isDaemon = true }
    }
    private val xhrConnections = ConcurrentHashMap<String, HttpURLConnection>()
    private val xhrAborted = ConcurrentHashMap.newKeySet<String>()
    private val downloads = ConcurrentHashMap<String, GmDownloadState>()

    private class GmDownloadState {
        val cancelled = AtomicBoolean(false)
        @Volatile var taskId: String? = null
    }

    private fun tokenOk(t: String?): Boolean = t != null && t == token

    private fun evalJs(js: String) {
        mainHandler.post {
            runCatching { webViewRef.get()?.evaluateJavascript(js, null) }
        }
    }

    /** 把结果回调给脚本。responseText 太长时分块传，避免一次传不动。 */
    private fun callback(cbId: String, type: String, result: JSONObject) {
        val text = result.optString("responseText", "")
        if (type == "load" && text.length > 100_000) {
            val chunks = text.chunked(100_000)
            result.remove("responseText")
            result.put("__chunked", true)
            chunks.forEachIndexed { index, part ->
                evalJs(
                    "window.__suiboGmChunk && window.__suiboGmChunk(" +
                        "${JSONObject.quote(cbId)},$index,${chunks.size},${JSONObject.quote(part)});"
                )
            }
        }
        evalJs(
            "window.__suiboGmCb && window.__suiboGmCb[${JSONObject.quote(cbId)}] && " +
                "window.__suiboGmCb[${JSONObject.quote(cbId)}](${JSONObject.quote(type)},$result);"
        )
    }

    // ---- GM_xmlhttpRequest ----

    @JavascriptInterface
    fun xhr(token: String, scriptId: String, cbId: String, optionsJson: String) {
        if (!tokenOk(token)) return
        executor.execute {
            try {
                val opts = JSONObject(optionsJson)
                val url = opts.optString("url")
                if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
                    callback(cbId, "error", JSONObject().put("error", "只支持 http/https 地址"))
                    return@execute
                }
                val result = doXhr(cbId, opts)
                if (xhrAborted.remove(cbId)) {
                    callback(cbId, "abort", JSONObject().put("error", "abort"))
                } else {
                    callback(cbId, "load", result)
                }
            } catch (e: SocketTimeoutException) {
                if (xhrAborted.remove(cbId)) {
                    callback(cbId, "abort", JSONObject().put("error", "abort"))
                } else {
                    callback(cbId, "timeout", JSONObject().put("error", "timeout"))
                }
            } catch (e: Exception) {
                if (xhrAborted.remove(cbId)) {
                    callback(cbId, "abort", JSONObject().put("error", "abort"))
                } else {
                    callback(
                        cbId, "error",
                        JSONObject().put("error", e.message ?: e.javaClass.simpleName),
                    )
                }
            } finally {
                xhrConnections.remove(cbId)
            }
        }
    }

    @JavascriptInterface
    fun abortXhr(token: String, cbId: String) {
        if (!tokenOk(token)) return
        xhrAborted += cbId
        runCatching { xhrConnections[cbId]?.disconnect() }
    }

    private fun doXhr(cbId: String, opts: JSONObject): JSONObject {
        var method = opts.optString("method", "GET").uppercase().ifEmpty { "GET" }
        var url = opts.optString("url")
        val headers = opts.optJSONObject("headers") ?: JSONObject()
        val data = if (opts.isNull("data")) null else opts.optString("data")
        val timeoutMs = opts.optLong("timeout", 0L)
        val responseType = opts.optString("responseType", "")
        val anonymous = opts.optBoolean("anonymous", false)

        var redirects = 0
        while (true) {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                instanceFollowRedirects = false
                connectTimeout = if (timeoutMs > 0) timeoutMs.coerceAtMost(120_000).toInt() else 30_000
                readTimeout = if (timeoutMs > 0) timeoutMs.coerceAtMost(120_000).toInt() else 60_000
                setRequestProperty("User-Agent", gmUserAgent())
            }
            xhrConnections[cbId] = conn
            var hasCookieHeader = false
            headers.keys().forEach { key ->
                if (key.equals("cookie", true)) hasCookieHeader = true
                if (!key.equals("host", true) && !key.equals("content-length", true) &&
                    !key.equals("connection", true)
                ) {
                    conn.setRequestProperty(key, headers.optString(key))
                }
            }
            if (!anonymous && !hasCookieHeader) {
                CookieManager.getInstance().getCookie(url)?.let {
                    conn.setRequestProperty("Cookie", it)
                }
            }
            if (data != null && method != "GET" && method != "HEAD") {
                conn.doOutput = true
                conn.outputStream.use { it.write(data.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            // 登录态 cookie 存回浏览器
            conn.headerFields.forEach { (key, values) ->
                if (key != null && key.equals("set-cookie", true)) {
                    values.forEach { cookie ->
                        CookieManager.getInstance().setCookie(url, cookie)
                    }
                }
            }
            CookieManager.getInstance().flush()

            if (status in setOf(301, 302, 303, 307, 308) && redirects < 10) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrEmpty()) break
                url = URL(URL(url), location).toString()
                if (status == 303 || ((status == 301 || status == 302) && method == "POST")) {
                    method = "GET"
                }
                redirects++
                continue
            }

            val contentType = conn.contentType ?: ""
            val stream = if (status >= 400) conn.errorStream else conn.inputStream
            val bytes = stream?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                val contentLength = conn.contentLengthLong
                var lastProgressAt = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    total += read
                    if (total > 32L * 1024 * 1024) {
                        throw IllegalStateException("返回内容太大")
                    }
                    val now = System.currentTimeMillis()
                    if (contentLength > 0 && now - lastProgressAt > 300) {
                        lastProgressAt = now
                        callback(
                            cbId, "progress",
                            JSONObject()
                                .put("loaded", total)
                                .put("total", contentLength)
                                .put("lengthComputable", true),
                        )
                    }
                }
                out.toByteArray()
            } ?: ByteArray(0)
            val headerText = buildString {
                conn.headerFields.forEach { (key, values) ->
                    if (key != null) values.forEach { append(key).append(": ").append(it).append("\r\n") }
                }
            }
            conn.disconnect()
            return JSONObject().apply {
                put("status", status)
                put("statusText", conn.responseMessage ?: "")
                put("finalUrl", url)
                put("responseHeaders", headerText)
                put("contentType", contentType)
                if (responseType == "arraybuffer" || responseType == "blob") {
                    put("responseBase64", Base64.getEncoder().encodeToString(bytes))
                    put("responseText", "")
                } else {
                    val charset = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE)
                        .find(contentType)?.groupValues?.get(1) ?: "UTF-8"
                    put(
                        "responseText",
                        runCatching { String(bytes, charset(charset)) }
                            .getOrDefault(String(bytes, Charsets.UTF_8)),
                    )
                }
            }
        }
        throw IllegalStateException("重定向次数太多")
    }

    // ---- GM_download（进本 App 的下载引擎，下载列表里能看到） ----

    @JavascriptInterface
    fun download(token: String, scriptId: String, cbId: String, dlId: String, optionsJson: String) {
        if (!tokenOk(token)) return
        val state = GmDownloadState()
        downloads[dlId] = state
        executor.execute {
            try {
                val opts = JSONObject(optionsJson)
                val url = opts.optString("url")
                if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
                    callback(cbId, "error", JSONObject().put("error", "只支持 http/https 地址"))
                    return@execute
                }
                doDownload(cbId, state, opts)
            } catch (e: Exception) {
                if (!state.cancelled.get()) {
                    callback(
                        cbId, "error",
                        JSONObject().put("error", e.message ?: e.javaClass.simpleName),
                    )
                }
            } finally {
                downloads.remove(dlId)
            }
        }
    }

    @JavascriptInterface
    fun abortDownload(token: String, dlId: String) {
        if (!tokenOk(token)) return
        downloads[dlId]?.let { state ->
            state.cancelled.set(true)
            // 取消下载引擎里的对应任务
            state.taskId?.let { id ->
                TaskStore.byId(id)?.let { task ->
                    task.status = TaskStatus.CANCELLED
                    TaskStore.update(task, persistNow = true)
                    TaskStore.remove(id)
                }
            }
        }
    }

    /**
     * GM_download 交给下载引擎：任务进下载列表（排队/断点续传/失败重试都走引擎），
     * 这里轮询任务进度回调给脚本。脚本给的自定义 headers 只带 Cookie/Referer
     * （引擎只支持这两个），其余 header 忽略——XVideos 脚本只用 url+name，不受影响。
     * 已下过同一个地址时引擎会查重跳过：已完成直接回调 load，正在下就跟着那个任务报进度。
     */
    private fun doDownload(cbId: String, state: GmDownloadState, opts: JSONObject) {
        val url = opts.optString("url")
        val rawName = opts.optString("name").substringAfterLast('/').substringAfterLast('\\')
        val kind = classifySniffUrl(url) ?: SniffKind.FILE
        val fileName = sanitizeSniffFileName(rawName).ifBlank { sniffFileName(url, kind) }
            .let {
                if (it.contains('.')) it
                else it + "." + sniffFileName(url, kind).substringAfterLast('.', "bin")
            }
        val headers = opts.optJSONObject("headers") ?: JSONObject()
        fun header(name: String): String {
            headers.keys().forEach { key ->
                if (key.equals(name, true)) return headers.optString(key)
            }
            return ""
        }
        val cookie = header("Cookie").ifBlank {
            runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull() ?: ""
        }
        val task = DownloadTask(
            title = fileName.substringBeforeLast('.', fileName),
            page = url,
            directUrl = url,
            kind = kind.taskKind,
            referer = header("Referer"),
            cookie = cookie,
            fileName = fileName,
        )
        val (added, _) = DownloadActions.add(appContext, listOf(task))
        val taskId = if (added > 0) {
            task.id
        } else {
            // 重复：找到已存在的那个任务跟着它报进度/结果
            TaskStore.tasks.value.firstOrNull { it.dedupeKey() == task.dedupeKey() }?.id
        }
        if (taskId == null) {
            callback(cbId, "error", JSONObject().put("error", "任务添加失败"))
            return
        }
        state.taskId = taskId
        var lastProgressAt = 0L
        while (true) {
            if (state.cancelled.get()) {
                callback(cbId, "error", JSONObject().put("error", "abort"))
                return
            }
            val current = TaskStore.byId(taskId)
            if (current == null) {
                callback(cbId, "error", JSONObject().put("error", "任务已被删除"))
                return
            }
            when (current.status) {
                TaskStatus.DONE -> {
                    val loaded = current.fileSize.takeIf { it > 0 }
                        ?: current.downloadedBytes
                    callback(
                        cbId, "load",
                        JSONObject().put("loaded", loaded).put("total", loaded),
                    )
                    return
                }
                TaskStatus.FAILED -> {
                    callback(
                        cbId, "error",
                        JSONObject().put("error", current.error.ifBlank { "下载失败" }),
                    )
                    return
                }
                TaskStatus.CANCELLED -> {
                    callback(cbId, "error", JSONObject().put("error", "abort"))
                    return
                }
                else -> {
                    val now = System.currentTimeMillis()
                    if (now - lastProgressAt > 500) {
                        lastProgressAt = now
                        val total = current.totalBytes
                        callback(
                            cbId, "progress",
                            JSONObject()
                                .put("loaded", current.downloadedBytes)
                                .put("total", if (total > 0) total else current.downloadedBytes)
                                .put("lengthComputable", total > 0),
                        )
                    }
                    Thread.sleep(500)
                }
            }
        }
    }

    // ---- GM 存值 / 日志 ----

    @JavascriptInterface
    fun getValue(token: String, scriptId: String, key: String): String {
        if (!tokenOk(token)) return ""
        return ScriptStore.getValue(appContext, scriptId, key) ?: ""
    }

    @JavascriptInterface
    fun setValue(token: String, scriptId: String, key: String, jsonValue: String) {
        if (!tokenOk(token)) return
        ScriptStore.setValue(appContext, scriptId, key, jsonValue)
    }

    @JavascriptInterface
    fun deleteValue(token: String, scriptId: String, key: String) {
        if (!tokenOk(token)) return
        ScriptStore.deleteValue(appContext, scriptId, key)
    }

    @JavascriptInterface
    fun listValues(token: String, scriptId: String): String {
        if (!tokenOk(token)) return "[]"
        return JSONArray(ScriptStore.listValues(appContext, scriptId)).toString()
    }

    @JavascriptInterface
    fun log(token: String, scriptId: String, message: String) {
        if (!tokenOk(token)) return
        android.util.Log.i("SuiboScript", message.take(500))
    }

    @JavascriptInterface
    fun toast(token: String, message: String) {
        if (!tokenOk(token)) return
        mainHandler.post {
            Toast.makeText(appContext, message.take(120), Toast.LENGTH_SHORT).show()
        }
    }

    private fun gmUserAgent(): String =
        runCatching { android.webkit.WebSettings.getDefaultUserAgent(appContext) }
            .getOrDefault("Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
}

// ---- 注入垫片 + 脚本注入 ----

/**
 * 把 GM 垫片和脚本代码包在一起。垫片定义 GM_xmlhttpRequest / GM_download /
 * GM_setValue 等和 unsafeWindow=window，脚本代码紧跟其后在同一作用域运行。
 */
fun buildGmInjection(script: StoredScript, token: String): String {
    val shim = GM_SHIM
        .replace("__TOKEN_JSON__", JSONObject.quote(token))
        .replace("__SID_JSON__", JSONObject.quote(script.id))
        .replace("__NAME_JSON__", JSONObject.quote(script.meta.name))
        .replace("__VERSION_JSON__", JSONObject.quote(script.meta.version))
        .replace("__NAMESPACE_JSON__", JSONObject.quote(script.meta.namespace))
    return shim + "\n" + script.code + "\n})();"
}

private val GM_SHIM = """
(function(){
try{
var __token=__TOKEN_JSON__;
var __sid=__SID_JSON__;
window.__suiboGmCb=window.__suiboGmCb||{};
window.__suiboGmChunkData=window.__suiboGmChunkData||{};
window.__suiboGmChunk=function(id,idx,total,part){
  var d=window.__suiboGmChunkData[id]||(window.__suiboGmChunkData[id]={parts:[],got:0});
  d.parts[idx]=part; d.got++;
  if(d.got>=total){ window.__suiboGmChunkData[id]=d.parts.join(''); }
};
function __reg(fn){
  var id='cb'+Date.now()+'_'+Math.random().toString(36).slice(2,10);
  window.__suiboGmCb[id]=fn;
  return id;
}
function __unreg(id){ try{delete window.__suiboGmCb[id];}catch(e){} }
function __dataToString(data){
  if(data===null||data===undefined) return null;
  if(typeof data==='string') return data;
  if(typeof URLSearchParams!=='undefined' && data instanceof URLSearchParams) return data.toString();
  if(typeof FormData!=='undefined' && data instanceof FormData){
    var parts=[]; var ok=true;
    data.forEach(function(v,k){ if(typeof v==='string'){parts.push(encodeURIComponent(k)+'='+encodeURIComponent(v));}else{ok=false;} });
    return ok?parts.join('&'):null;
  }
  return String(data);
}
var GM_xmlhttpRequest=function(details){
  details=details||{};
  var cbId=__reg(function(type,res){
    res=res||{};
    if(res.__chunked){
      var assembled=window.__suiboGmChunkData[cbId];
      res.responseText=(typeof assembled==='string')?assembled:'';
      try{delete window.__suiboGmChunkData[cbId];}catch(e){}
    }
    if(type!=='progress') __unreg(cbId);
    if(res.responseBase64!==undefined && res.responseBase64!==''){
      try{
        var bin=atob(res.responseBase64);
        var bytes=new Uint8Array(bin.length);
        for(var i=0;i<bin.length;i++) bytes[i]=bin.charCodeAt(i);
        res.response=(details.responseType==='blob')
          ? new Blob([bytes],{type:res.contentType||''})
          : bytes.buffer;
      }catch(e){ res.response=null; }
    }else if(details.responseType==='json'){
      try{ res.response=JSON.parse(res.responseText); }catch(e){ res.response=null; }
    }else{
      res.response=res.responseText;
    }
    res.readyState=4;
    res.responseXML=null;
    try{ if(details.onreadystatechange) details.onreadystatechange(res); }catch(e){}
    try{
      if(type==='load' && details.onload) details.onload(res);
      else if(type==='error' && details.onerror) details.onerror(res);
      else if(type==='timeout' && details.ontimeout) details.ontimeout(res);
      else if(type==='abort' && details.onabort) details.onabort(res);
      else if(type==='progress' && details.onprogress) details.onprogress(res);
    }catch(e){ console.error(e); }
  });
  var opts={
    method:details.method||'GET',
    url:details.url||'',
    headers:details.headers||{},
    data:__dataToString(details.data),
    timeout:details.timeout||0,
    responseType:details.responseType||'',
    anonymous:!!details.anonymous
  };
  try{ __SuiboGM.xhr(__token,__sid,cbId,JSON.stringify(opts)); }
  catch(e){ __unreg(cbId); if(details.onerror) details.onerror({error:String(e)}); }
  return {abort:function(){ try{__SuiboGM.abortXhr(__token,cbId);}catch(e){} }};
};
var GM_download=function(details,name){
  if(typeof details==='string'){ details={url:details,name:name||''}; }
  details=details||{};
  var dlId='dl'+Date.now()+'_'+Math.random().toString(36).slice(2,10);
  var cbId=__reg(function(type,res){
    res=res||{};
    if(type!=='progress') __unreg(cbId);
    try{
      if(type==='load' && details.onload) details.onload(res);
      else if(type==='error' && details.onerror) details.onerror(res);
      else if(type==='timeout' && details.ontimeout) details.ontimeout(res);
      else if(type==='progress' && details.onprogress) details.onprogress(res);
    }catch(e){ console.error(e); }
  });
  var opts={
    url:details.url||'',
    name:details.name||'',
    headers:details.headers||{},
    timeout:details.timeout||0
  };
  try{ __SuiboGM.download(__token,__sid,cbId,dlId,JSON.stringify(opts)); }
  catch(e){ __unreg(cbId); if(details.onerror) details.onerror({error:String(e)}); }
  return {abort:function(){ try{__SuiboGM.abortDownload(__token,dlId);}catch(e){} }};
};
var GM_setValue=function(k,v){
  try{ __SuiboGM.setValue(__token,__sid,String(k),JSON.stringify(v===undefined?null:v)); }catch(e){}
};
var GM_getValue=function(k,def){
  try{
    var s=__SuiboGM.getValue(__token,__sid,String(k));
    if(s===null||s===undefined||s==='') return def;
    return JSON.parse(s);
  }catch(e){ return def; }
};
var GM_deleteValue=function(k){
  try{ __SuiboGM.deleteValue(__token,__sid,String(k)); }catch(e){}
};
var GM_listValues=function(){
  try{ return JSON.parse(__SuiboGM.listValues(__token,__sid)); }catch(e){ return []; }
};
var GM_addStyle=function(css){
  var s=document.createElement('style');
  s.textContent=css;
  (document.head||document.documentElement).appendChild(s);
  return s;
};
var GM_log=function(){
  var msg=Array.prototype.join.call(arguments,' ');
  try{ __SuiboGM.log(__token,__sid,msg); }catch(e){}
  console.log.apply(console,arguments);
};
var GM_registerMenuCommand=function(){ return 0; };
var GM_unregisterMenuCommand=function(){};
var GM_notification=function(details){
  var text=(typeof details==='string')?details:((details&&details.text)||'');
  try{ __SuiboGM.toast(__token,String(text)); }catch(e){}
};
var GM_info={
  script:{name:__NAME_JSON__,version:__VERSION_JSON__,namespace:__NAMESPACE_JSON__},
  scriptHandler:'随播',
  version:'1.0'
};
var GM={
  xmlHttpRequest:function(details){
    return new Promise(function(resolve,reject){
      details=details||{};
      var oldLoad=details.onload, oldError=details.onerror, oldTimeout=details.ontimeout;
      details.onload=function(res){ if(oldLoad)oldLoad(res); resolve(res); };
      details.onerror=function(res){ if(oldError)oldError(res); reject(res); };
      details.ontimeout=function(res){ if(oldTimeout)oldTimeout(res); reject(res); };
      GM_xmlhttpRequest(details);
    });
  },
  download:function(details){
    return new Promise(function(resolve,reject){
      details=details||{};
      var oldLoad=details.onload, oldError=details.onerror;
      details.onload=function(res){ if(oldLoad)oldLoad(res); resolve(res); };
      details.onerror=function(res){ if(oldError)oldError(res); reject(res); };
      GM_download(details);
    });
  },
  setValue:function(k,v){ GM_setValue(k,v); return Promise.resolve(); },
  getValue:function(k,def){ return Promise.resolve(GM_getValue(k,def)); },
  deleteValue:function(k){ GM_deleteValue(k); return Promise.resolve(); },
  listValues:function(){ return Promise.resolve(GM_listValues()); },
  addStyle:function(css){ return Promise.resolve(GM_addStyle(css)); },
  log:GM_log,
  info:GM_info,
  registerMenuCommand:function(){ return Promise.resolve(0); }
};
var unsafeWindow=window;
}catch(e){ console.error('[随播] 脚本垫片出错',e); return; }
""".trimIndent()

/**
 * 把匹配当前网址的脚本注入页面。
 * phase="start" 只注入 @run-at document-start 的（在页面开始显示时调用，
 * 尽量早但已保证是新页面的上下文）；phase="end" 注入其余
 * （document-end / document-idle / 没写，页面加载完调用）。
 * alreadyInjected 记这一页已经注入过的脚本 id，防重复注入。
 */
fun injectUserScripts(
    webView: WebView,
    context: Context,
    url: String,
    phase: String,
    token: String,
    alreadyInjected: MutableSet<String>,
) {
    val scripts = runCatching { ScriptStore.loadForInjection(context) }.getOrDefault(emptyList())
    for (script in scripts) {
        if (!script.enabled) continue
        val isStart = script.meta.runAt == "document-start"
        if (phase == "start" && !isStart) continue
        if (phase == "end" && isStart) continue
        if (script.meta.runAt == "context-menu") continue
        if (!scriptMatchesUrl(script.meta, url)) continue
        val key = script.id + "|" + phase
        if (!alreadyInjected.add(key)) continue
        runCatching {
            webView.evaluateJavascript(buildGmInjection(script, token), null)
        }
    }
}

// ---- 脚本管理界面（设置「浏览器与脚本」组里）----

private fun demoStoredScripts(): List<StoredScript> = listOf(
    StoredScript(
        id = BUILTIN_XVIDEOS_SCRIPT_ID,
        meta = UserScriptMeta(
            name = "XVideos 一键下载",
            namespace = "local.xvideos.downloader",
            version = "3.9.18",
            description = "作者主页自由勾选批量下载；单个视频一键下载",
            author = "Muse",
            updateUrl = "https://raw.githubusercontent.com/itttmai9/suibo/main/" +
                "userscript/xvideos-downloader-suibo.user.js",
            matches = listOf("*://*.xvideos.com/*", "*://xvideos.com/*"),
            grants = listOf("GM_download", "GM_xmlhttpRequest", "unsafeWindow"),
            runAt = "document-idle",
        ),
        code = "// ==UserScript==\n// @name XVideos 一键下载\n// ==/UserScript==\n",
        enabled = false,
        builtin = true,
    ),
    // 演示同名去重：已导入/更新版与内置同名时列表只显示这一条（开着）
    StoredScript(
        id = "demo-xvideos-updated",
        meta = UserScriptMeta(
            name = "XVideos 一键下载",
            namespace = "local.xvideos.downloader",
            version = "3.9.31",
            description = "作者主页自由勾选批量下载；单个视频一键下载",
            author = "Muse",
            updateUrl = "https://raw.githubusercontent.com/itttmai9/suibo/main/" +
                "userscript/xvideos-downloader-suibo.user.js",
            matches = listOf("*://*.xvideos.com/*", "*://xvideos.com/*"),
            runAt = "document-idle",
        ),
        code = "// ==UserScript==\n// @name XVideos 一键下载\n// ==/UserScript==\n",
        enabled = true,
    ),
    StoredScript(
        id = "demo-night",
        meta = UserScriptMeta(
            name = "网页夜间模式",
            version = "1.2",
            description = "把网页背景变深色",
            matches = listOf("*://*/*"),
            runAt = "document-end",
        ),
        code = "// ==UserScript==\n// @name 网页夜间模式\n// ==/UserScript==\n",
        enabled = false,
    ),
)

/** 把脚本里写的网址规则翻成大白话给用户看（比如某站点的规则 -> xvideos.com）。 */
internal fun plainScriptSiteText(pattern: String): String {
    val p = pattern.trim()
    if (p.isEmpty() || p == "*" || p == "<all_urls>" ||
        p == "*://*/*" || p == "*://*"
    ) {
        return "所有网页"
    }
    val host = p.substringAfter("://", p)
        .substringBefore('/')
        .removePrefix("*.")
        .trim()
    return if (host.isEmpty() || host == "*") "所有网页" else host
}

/** 每个脚本的更新检查状态（界面用）。 */
private sealed interface ScriptUpdateUiState {
    data object Checking : ScriptUpdateUiState
    data object UpToDate : ScriptUpdateUiState
    data class Available(val meta: UserScriptMeta, val code: String) : ScriptUpdateUiState
    data class Failed(val message: String) : ScriptUpdateUiState
    data object Updating : ScriptUpdateUiState
}

/** 等用户确认安装的脚本（在线库/贴链接下载后先弹确认）。 */
private data class PendingInstall(
    val meta: UserScriptMeta,
    val code: String,
    /** 来源作者（在线库给的；脚本自己写了 @author 时优先用脚本的）。 */
    val sourceAuthor: String = "",
)

@Composable
internal fun ScriptManagerSection(demo: Boolean, onExpectExternalUi: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scripts by remember {
        mutableStateOf(
            if (demo) {
                demoStoredScripts().filterNot { it.builtin }
            } else {
                ScriptStore.load(context)
            }
        )
    }
    var builtinScript by remember {
        mutableStateOf(
            if (demo) {
                demoStoredScripts().firstOrNull { it.builtin }
            } else {
                ScriptStore.loadBuiltin(context)
            }
        )
    }
    var showPaste by remember { mutableStateOf(false) }
    var showUrl by remember { mutableStateOf(false) }
    var showOnline by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<StoredScript?>(null) }
    var deleting by remember { mutableStateOf<StoredScript?>(null) }
    var importing by remember { mutableStateOf(false) }
    var pendingInstall by remember { mutableStateOf<PendingInstall?>(null) }
    var updateStates by remember {
        mutableStateOf<Map<String, ScriptUpdateUiState>>(emptyMap())
    }
    var checkingAll by remember { mutableStateOf(false) }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    fun importCode(code: String) {
        if (demo) {
            toast("演示模式，不真的导入")
            return
        }
        val meta = parseUserScriptMeta(code)
        if (meta == null) {
            toast("这不是能用的脚本：没找到脚本的说明部分")
            return
        }
        val (next, replaced) = ScriptStore.upsert(context, meta, code)
        scripts = next
        toast(if (replaced) "已更新「${meta.name}」" else "已导入「${meta.name}」")
    }

    /** 在线/贴链接下载回来的脚本：先校验，再弹确认，确认了才装。 */
    fun requestInstall(code: String, sourceAuthor: String = "") {
        when (val v = validateDownloadedScript(code)) {
            is ScriptValidation.Err -> toast(v.message)
            is ScriptValidation.Ok -> pendingInstall = PendingInstall(v.meta, code, sourceAuthor)
        }
    }

    fun setUpdateState(id: String, state: ScriptUpdateUiState?) {
        updateStates = if (state == null) {
            updateStates - id
        } else {
            updateStates + (id to state)
        }
    }

    /** 联网查一个脚本有没有新版（结果写进 updateStates）。 */
    fun checkUpdate(script: StoredScript, onDone: ((ScriptUpdateCheck) -> Unit)? = null) {
        if (demo) {
            toast("演示模式，不真的联网")
            return
        }
        if (updateStates[script.id] == ScriptUpdateUiState.Checking) return
        setUpdateState(script.id, ScriptUpdateUiState.Checking)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                checkScriptUpdateOnline(script.meta)
            }
            setUpdateState(
                script.id,
                when (result) {
                    is ScriptUpdateCheck.Available ->
                        ScriptUpdateUiState.Available(result.meta, result.code)
                    is ScriptUpdateCheck.UpToDate -> ScriptUpdateUiState.UpToDate
                    is ScriptUpdateCheck.Failed -> ScriptUpdateUiState.Failed(result.message)
                    is ScriptUpdateCheck.NotHttps ->
                        ScriptUpdateUiState.Failed("更新地址不是 https，不安全，没敢查")
                    ScriptUpdateCheck.NoUpdateUrl -> null
                },
            )
            onDone?.invoke(result)
        }
    }

    /** 把查到的新版装上：保留开关状态；内置脚本的新版装成普通脚本，内置那份自动让位。 */
    fun applyUpdate(script: StoredScript, available: ScriptUpdateUiState.Available) {
        if (demo) {
            toast("演示模式，不真的更新")
            return
        }
        setUpdateState(script.id, ScriptUpdateUiState.Updating)
        val (next, _) = ScriptStore.upsert(context, available.meta, available.code)
        scripts = if (script.builtin) {
            // 开关取「内置/已导入任一开着就开」：更新不能把开着的变关。
            // 更新版装成普通脚本后，内置那份在列表里自动让位，只留一条。
            val installed = next.first { sameScriptIdentity(it.meta, available.meta) }
            ScriptStore.setEnabled(
                context,
                installed.id,
                script.enabled || installed.enabled,
            )
        } else {
            next
        }
        setUpdateState(script.id, ScriptUpdateUiState.UpToDate)
        toast(
            if (script.builtin) {
                "已更新到 ${available.meta.version}，开关保持不变"
            } else {
                "「${script.meta.name}」已更新到 ${available.meta.version}"
            }
        )
    }

    /** 全部检查：有更新地址的挨个查，最后汇总一句。 */
    fun checkAllUpdates() {
        if (demo) {
            toast("演示模式，不真的联网")
            return
        }
        if (checkingAll) return
        val targets = visibleScripts(builtinScript, scripts)
            .filter { it.meta.effectiveUpdateUrl.isNotEmpty() }
        if (targets.isEmpty()) {
            toast("这些脚本都没有更新地址，没法联网检查")
            return
        }
        checkingAll = true
        scope.launch {
            var available = 0
            var failed = 0
            for (script in targets) {
                setUpdateState(script.id, ScriptUpdateUiState.Checking)
                val result = withContext(Dispatchers.IO) {
                    checkScriptUpdateOnline(script.meta)
                }
                when (result) {
                    is ScriptUpdateCheck.Available -> {
                        available++
                        setUpdateState(
                            script.id,
                            ScriptUpdateUiState.Available(result.meta, result.code),
                        )
                    }
                    is ScriptUpdateCheck.UpToDate ->
                        setUpdateState(script.id, ScriptUpdateUiState.UpToDate)
                    is ScriptUpdateCheck.Failed -> {
                        failed++
                        setUpdateState(script.id, ScriptUpdateUiState.Failed(result.message))
                    }
                    is ScriptUpdateCheck.NotHttps -> {
                        failed++
                        setUpdateState(
                            script.id,
                            ScriptUpdateUiState.Failed("更新地址不是 https，不安全，没敢查"),
                        )
                    }
                    ScriptUpdateCheck.NoUpdateUrl -> setUpdateState(script.id, null)
                }
            }
            checkingAll = false
            toast(
                when {
                    available > 0 && failed > 0 ->
                        "查了 ${targets.size} 个，$available 个有新版，$failed 个没查成"
                    available > 0 -> "查了 ${targets.size} 个，$available 个有新版"
                    failed > 0 -> "查了 ${targets.size} 个，$failed 个没查成，其余都是最新"
                    else -> "查了 ${targets.size} 个，都是最新版"
                }
            )
        }
    }

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        onExpectExternalUi(false)
        if (uri != null && !demo) {
            importing = true
            scope.launch {
                val code = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val bytes = input.readBytes()
                            if (bytes.size > 3 * 1024 * 1024) {
                                throw IllegalStateException("文件太大")
                            }
                            String(bytes, Charsets.UTF_8)
                        }
                    }.getOrNull()
                }
                importing = false
                if (code.isNullOrBlank()) toast("读不到这个文件") else importCode(code)
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    modifier = Modifier.size(42.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(AppIcons.Code, contentDescription = null)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "油猴脚本",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "打开匹配的网页时自动运行",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Text(
                    "只导入你信得过的脚本。脚本能在网页里做很多事，来历不明的脚本不要装。",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(12.dp))
            // 三个并排太挤（每个只有约 90dp，字会被截断）：
            // 主按钮占满一行，另两个在下面平分。
            Button(
                onClick = {
                    if (demo) {
                        toast("演示模式，不真的导入")
                    } else {
                        onExpectExternalUi(true)
                        runCatching { fileLauncher.launch(arrayOf("*/*")) }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) { Text("从文件导入", maxLines = 1, softWrap = false) }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { showPaste = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) { Text("粘贴导入", maxLines = 1, softWrap = false) }
                OutlinedButton(
                    onClick = { showUrl = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) { Text("网址导入", maxLines = 1, softWrap = false) }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { showOnline = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) { Text("在线脚本库", maxLines = 1, softWrap = false) }
                OutlinedButton(
                    onClick = { checkAllUpdates() },
                    enabled = !checkingAll,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        if (checkingAll) "正在检查…" else "全部检查更新",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (importing) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "正在导入…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            val shownScripts = visibleScripts(builtinScript, scripts)
            if (shownScripts.isEmpty()) {
                Text(
                    "还没有脚本。把脚本文件（.user.js）导进来就能用。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                shownScripts.forEachIndexed { index, script ->
                    if (index > 0) Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                script.meta.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = listOf(
                                if (script.builtin) "内置" else "",
                                if (script.meta.version.isNotEmpty()) {
                                    "版本 ${script.meta.version}"
                                } else "",
                                (script.meta.matches.firstOrNull()
                                    ?: script.meta.includes.firstOrNull())
                                    ?.let { "在 ${plainScriptSiteText(it)} 运行" }
                                    ?: "在所有网页运行",
                            ).filter { it.isNotEmpty() }.joinToString("  ·  ")
                            Text(
                                sub,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { viewing = script }) {
                            Icon(
                                AppIcons.Info,
                                contentDescription = "查看脚本",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!script.builtin) {
                            IconButton(onClick = { deleting = script }) {
                                Icon(
                                    AppIcons.Trash,
                                    contentDescription = "删除脚本",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Switch(
                            checked = script.enabled,
                            onCheckedChange = { on ->
                                if (script.builtin) {
                                    builtinScript = script.copy(enabled = on)
                                    if (!demo) {
                                        ScriptStore.setBuiltinEnabled(context, on)
                                    }
                                } else {
                                    scripts = if (demo) {
                                        scripts.map {
                                            if (it.id == script.id) {
                                                it.copy(enabled = on)
                                            } else {
                                                it
                                            }
                                        }
                                    } else {
                                        ScriptStore.setEnabled(context, script.id, on)
                                    }
                                }
                            },
                        )
                    }
                    // 更新状态行：没更新地址就直说，有新版给一键更新
                    val updateUrl = script.meta.effectiveUpdateUrl
                    val state = updateStates[script.id]
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            when {
                                updateUrl.isEmpty() -> "没有更新地址，不能联网更新"
                                !isHttpsScriptUrl(updateUrl) ->
                                    "更新地址不是 https，不安全，不能联网更新"
                                state == ScriptUpdateUiState.Checking -> "正在检查更新…"
                                state == ScriptUpdateUiState.Updating -> "正在更新…"
                                state == ScriptUpdateUiState.UpToDate -> "已是最新版"
                                state is ScriptUpdateUiState.Available ->
                                    "有新版 ${state.meta.version}"
                                state is ScriptUpdateUiState.Failed -> state.message
                                else -> ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state is ScriptUpdateUiState.Available) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (updateUrl.isNotEmpty() && isHttpsScriptUrl(updateUrl)) {
                            if (state is ScriptUpdateUiState.Available) {
                                TextButton(
                                    onClick = { applyUpdate(script, state) },
                                ) { Text("更新到 ${state.meta.version}") }
                            } else {
                                TextButton(
                                    onClick = { checkUpdate(script) },
                                    enabled = state != ScriptUpdateUiState.Checking &&
                                        state != ScriptUpdateUiState.Updating,
                                ) { Text("检查更新") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPaste) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPaste = false },
            title = { Text("粘贴脚本") },
            text = {
                Column {
                    Text(
                        "把完整的脚本内容粘进来。只导入你信得过的脚本。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 160.dp, max = 280.dp),
                        placeholder = { Text("// ==UserScript== …") },
                        textStyle = MaterialTheme.typography.bodySmall
                            .copy(fontFamily = FontFamily.Monospace),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPaste = false
                        if (text.isNotBlank()) importCode(text)
                    },
                ) { Text("导入") }
            },
            dismissButton = {
                TextButton(onClick = { showPaste = false }) { Text("取消") }
            },
        )
    }

    if (showUrl) {
        var urlText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showUrl = false },
            title = { Text("从网址导入") },
            text = {
                Column {
                    Text(
                        "填脚本文件的下载地址，只支持 https。下载后会先让你确认再装。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = urlText,
                        onValueChange = { urlText = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("https://…/xxx.user.js") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showUrl = false
                        val url = urlText.trim()
                        if (url.isEmpty()) return@TextButton
                        if (demo) {
                            toast("演示模式，不真的导入")
                            return@TextButton
                        }
                        if (!isHttpsScriptUrl(url)) {
                            toast("只支持 https 链接，http 的不安全，没敢下")
                            return@TextButton
                        }
                        importing = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { fetchHttpsText(url) }
                            }
                            importing = false
                            result.fold(
                                onSuccess = { code -> requestInstall(code) },
                                onFailure = { e ->
                                    toast(e.message ?: "下载不到这个脚本，检查一下网址")
                                },
                            )
                        }
                    },
                ) { Text("下载") }
            },
            dismissButton = {
                TextButton(onClick = { showUrl = false }) { Text("取消") }
            },
        )
    }

    viewing?.let { script ->
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text(script.meta.name) },
            text = {
                Column {
                    val info = listOf(
                        if (script.meta.version.isNotEmpty()) {
                            "版本 ${script.meta.version}"
                        } else "",
                        if (script.meta.author.isNotEmpty()) {
                            "作者 ${script.meta.author}"
                        } else "",
                        script.meta.description,
                        when {
                            script.meta.effectiveUpdateUrl.isEmpty() ->
                                "没有更新地址，不能联网更新"
                            !isHttpsScriptUrl(script.meta.effectiveUpdateUrl) ->
                                "更新地址不是 https，不能联网更新"
                            else -> "能联网检查更新"
                        },
                        (script.meta.matches + script.meta.includes)
                            .map { plainScriptSiteText(it) }
                            .distinct()
                            .joinToString("\n") { "在 $it 运行" },
                    ).filter { it.isNotEmpty() }.joinToString("\n")
                    if (info.isNotEmpty()) {
                        Text(
                            info,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    val shownCode = if (script.code.length > 60_000) {
                        script.code.take(60_000) + "\n…（太长，只显示前面一部分）"
                    } else {
                        script.code
                    }
                    SelectionContainer {
                        Text(
                            shownCode,
                            modifier = Modifier
                                .heightIn(max = 380.dp)
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState()),
                            style = MaterialTheme.typography.bodySmall
                                .copy(fontFamily = FontFamily.Monospace),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewing = null }) { Text("关闭") }
            },
        )
    }

    deleting?.let { script ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除脚本？") },
            text = { Text("「${script.meta.name}」会被删掉，它存的数据也会一起清掉。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        scripts = if (demo) {
                            scripts.filterNot { it.id == script.id }
                        } else {
                            ScriptStore.delete(context, script.id)
                        }
                        deleting = null
                        toast("已删除")
                    },
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("取消") }
            },
        )
    }

    if (showOnline) {
        OnlineScriptDialog(
            demo = demo,
            onDismiss = { showOnline = false },
            onDownloaded = { code, author ->
                showOnline = false
                requestInstall(code, author)
            },
        )
    }

    // 安装确认：在线库和贴链接下载的脚本都先过这一关
    pendingInstall?.let { pending ->
        val meta = pending.meta
        val already = scripts.firstOrNull {
            it.meta.name == meta.name && it.meta.namespace == meta.namespace
        }
        val sites = (meta.matches + meta.includes)
            .map { plainScriptSiteText(it) }
            .distinct()
        AlertDialog(
            onDismissRequest = { pendingInstall = null },
            title = { Text("安装这个脚本？") },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        meta.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    val author = meta.author.ifEmpty { pending.sourceAuthor }
                    val lines = listOf(
                        if (author.isNotEmpty()) "作者 $author" else "",
                        if (meta.version.isNotEmpty()) "版本 ${meta.version}" else "",
                        meta.description,
                        if (already != null) {
                            "你已经装过同名脚本（版本 ${already.meta.version.ifEmpty { "未知" }}），" +
                                "装了会替换掉旧的，开关状态不变"
                        } else {
                            ""
                        },
                    ).filter { it.isNotEmpty() }
                    if (lines.isNotEmpty()) {
                        Text(
                            lines.joinToString("\n"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    Text(
                        "会在这些网页上运行：",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (sites.isEmpty()) {
                            "所有网页"
                        } else {
                            sites.joinToString("\n")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "脚本能在网页里做很多事，只装你信得过的。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingInstall = null
                        importCode(pending.code)
                    },
                ) { Text(if (already != null) "替换安装" else "安装") }
            },
            dismissButton = {
                TextButton(onClick = { pendingInstall = null }) { Text("取消") }
            },
        )
    }
}
