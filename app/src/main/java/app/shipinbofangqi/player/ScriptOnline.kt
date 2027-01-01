package app.shipinbofangqi.player

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/**
 * 脚本联网更新 + 在线脚本库（脚本猫 ScriptCat）。
 *
 * 为什么不用 Greasy Fork 搜索：2027-01-01 实测 greasyfork.org 主站
 * （含 /scripts.json 搜索接口）被 Cloudflare 拦下返回 403 验证页，
 * App 里直连大概率同样被拦；脚本猫 scriptcat.org 的公开接口可达，
 * 搜索和下载都通。Greasy Fork 的脚本文件直链
 * （update.greasyfork.org/...user.js）实测可达，贴链接安装照样能装。
 *
 * 安全规矩：更新/安装只认 https 链接，http 直接拒绝；
 * 下载有大小上限；下回来的内容必须带 ==UserScript== 头且有 @name；
 * 更新时新版 @name 必须和旧版一致，不一致不替换。
 */

/** 脚本文件大小上限（和文件导入一致）。 */
const val SCRIPT_MAX_BYTES = 3 * 1024 * 1024

/** 在线脚本库一页多少条。 */
const val ONLINE_SCRIPT_PAGE_SIZE = 20

/** 只认 https:// 开头的链接（大小写不敏感），其余一律拒绝。 */
fun isHttpsScriptUrl(url: String): Boolean =
    url.trim().startsWith("https://", ignoreCase = true)

/**
 * 比较两个脚本版本号：返回负数/0/正数 = a 更旧/相同/a 更新。
 * 按 . - _ + 切段，纯数字段按数值比，其余按文字比；缺的段当 0，
 * 所以 1.0 和 1.0.0 相同，3.9.17 < 3.9.18，20231121.2 > 20231121.1。
 * 空版本号当最旧。
 */
fun compareScriptVersions(a: String, b: String): Int {
    fun parts(v: String): List<String> =
        v.trim().split('.', '-', '_', '+').filter { it.isNotEmpty() }
    val pa = parts(a)
    val pb = parts(b)
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val sa = pa.getOrElse(i) { "0" }
        val sb = pb.getOrElse(i) { "0" }
        val na = sa.toLongOrNull()
        val nb = sb.toLongOrNull()
        val cmp = if (na != null && nb != null) {
            na.compareTo(nb)
        } else {
            sa.lowercase().compareTo(sb.lowercase())
        }
        if (cmp != 0) return cmp
    }
    return 0
}

/** 下载回来的脚本校验结果。 */
sealed interface ScriptValidation {
    data class Ok(val meta: UserScriptMeta) : ScriptValidation
    data class Err(val message: String) : ScriptValidation
}

/**
 * 校验下载回来的脚本内容：不能为空、不能太大、必须有
 * ==UserScript== 头和 @name；给了 expectedName（更新场景）时
 * 名字必须一致，防止更新地址被换成别的脚本。
 */
fun validateDownloadedScript(code: String, expectedName: String? = null): ScriptValidation {
    if (code.isBlank()) return ScriptValidation.Err("下回来的内容是空的")
    if (code.toByteArray(Charsets.UTF_8).size > SCRIPT_MAX_BYTES) {
        return ScriptValidation.Err("脚本太大了，不敢装")
    }
    if (!code.contains("==UserScript==") || !code.contains("==/UserScript==")) {
        return ScriptValidation.Err("这不是油猴脚本：没找到脚本的说明部分")
    }
    val meta = parseUserScriptMeta(code)
        ?: return ScriptValidation.Err("这不是能用的脚本：没找到脚本名字")
    if (expectedName != null && meta.name != expectedName) {
        return ScriptValidation.Err(
            "下回来的脚本叫「${meta.name}」，和现在的「$expectedName」不是同一个，没敢替换"
        )
    }
    return ScriptValidation.Ok(meta)
}

/** 检查更新的结果（不含网络动作，方便单测）。 */
sealed interface ScriptUpdateCheck {
    /** 脚本没写更新地址。 */
    data object NoUpdateUrl : ScriptUpdateCheck

    /** 更新地址不是 https，拒绝联网。 */
    data class NotHttps(val url: String) : ScriptUpdateCheck

    /** 已是最新（remoteVersion 是网上那份的版本号）。 */
    data class UpToDate(val remoteVersion: String) : ScriptUpdateCheck

    /** 有新版，code/meta 是已校验通过的新版脚本。 */
    data class Available(val meta: UserScriptMeta, val code: String) : ScriptUpdateCheck

    /** 没查成（网络失败、下回来的不是同一个脚本等），message 是大白话。 */
    data class Failed(val message: String) : ScriptUpdateCheck
}

/** 拿下回来的新版内容和当前脚本比对，得出检查结果。纯逻辑。 */
fun evaluateScriptUpdate(current: UserScriptMeta, downloadedCode: String): ScriptUpdateCheck {
    return when (val v = validateDownloadedScript(downloadedCode, expectedName = current.name)) {
        is ScriptValidation.Err -> ScriptUpdateCheck.Failed(v.message)
        is ScriptValidation.Ok ->
            if (compareScriptVersions(v.meta.version, current.version) > 0) {
                ScriptUpdateCheck.Available(v.meta, downloadedCode)
            } else {
                ScriptUpdateCheck.UpToDate(v.meta.version)
            }
    }
}

/** 联网下载失败时抛这个，message 直接能给用户看。 */
class ScriptFetchException(message: String) : Exception(message)

/**
 * 从 https 链接下载文本（脚本/接口返回都走这里）。
 * 只认 https；跳转也只跟 https 的，最多跟 5 次；
 * 超过 maxBytes 立刻停。失败抛 ScriptFetchException（大白话）。
 */
fun fetchHttpsText(url: String, maxBytes: Int = SCRIPT_MAX_BYTES): String {
    var current = url.trim()
    if (!isHttpsScriptUrl(current)) {
        throw ScriptFetchException("只支持 https 链接，http 的不安全，没敢下")
    }
    var redirects = 0
    while (true) {
        val conn = try {
            (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36",
                )
                setRequestProperty("Accept", "application/json, text/plain, */*")
            }
        } catch (e: Exception) {
            throw ScriptFetchException("链接打不开，检查一下网址")
        }
        try {
            val status = try {
                conn.responseCode
            } catch (e: Exception) {
                throw ScriptFetchException("连不上，检查一下网络再试")
            }
            if (status in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                if (location.isNullOrEmpty() || redirects >= 5) {
                    throw ScriptFetchException("这个链接一直跳转，下不下来")
                }
                val next = URL(URL(current), location).toString()
                if (!isHttpsScriptUrl(next)) {
                    throw ScriptFetchException("这个链接跳到了不安全的 http 地址，没敢跟")
                }
                current = next
                redirects++
                continue
            }
            if (status !in 200..299) {
                throw ScriptFetchException(
                    if (status == 403) {
                        "对方网站把下载拦下了（403），换个链接试试"
                    } else {
                        "下载失败（对方返回 $status）"
                    }
                )
            }
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > maxBytes) {
                        throw ScriptFetchException("下回来的内容太大了，没敢装")
                    }
                }
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * 联网检查一个脚本有没有新版（在 IO 线程调用）。
 * 没更新地址/地址不安全直接返回对应结果，不发请求。
 */
fun checkScriptUpdateOnline(meta: UserScriptMeta): ScriptUpdateCheck {
    val url = meta.effectiveUpdateUrl
    if (url.isEmpty()) return ScriptUpdateCheck.NoUpdateUrl
    if (!isHttpsScriptUrl(url)) return ScriptUpdateCheck.NotHttps(url)
    val code = try {
        fetchHttpsText(url)
    } catch (e: ScriptFetchException) {
        return ScriptUpdateCheck.Failed(e.message ?: "检查失败，稍后再试")
    } catch (e: Exception) {
        return ScriptUpdateCheck.Failed("检查失败，检查一下网络再试")
    }
    return evaluateScriptUpdate(meta, code)
}

// ---- 在线脚本库：脚本猫 ScriptCat 公开接口 ----

/** 在线脚本库里的一条。 */
data class OnlineScript(
    val id: Long,
    val name: String,
    val author: String,
    val description: String,
    val totalInstall: Long,
    val score: Double,
) {
    /** 这个脚本文件的下载地址（https）。 */
    val codeUrl: String get() = "https://scriptcat.org/scripts/code/$id/script.user.js"
}

/** 热门列表接口地址（page 从 1 开始）。 */
fun scriptCatHotUrl(page: Int): String =
    "https://scriptcat.org/api/v2/scripts?sort=today_download" +
        "&page=${page.coerceAtLeast(1)}&size=$ONLINE_SCRIPT_PAGE_SIZE"

/** 关键词搜索接口地址（page 从 1 开始）。 */
fun scriptCatSearchUrl(keyword: String, page: Int): String =
    "https://scriptcat.org/api/v2/scripts?keyword=" +
        URLEncoder.encode(keyword.trim(), "UTF-8") +
        "&page=${page.coerceAtLeast(1)}&size=$ONLINE_SCRIPT_PAGE_SIZE"

/**
 * 解析脚本猫列表接口返回：{"code":0,"data":{"list":[...],"total":N}}。
 * 解析不了返回空列表和 0，不抛异常。
 */
fun parseScriptCatList(json: String): Pair<List<OnlineScript>, Int> {
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList<OnlineScript>() to 0
    if (root.optInt("code", -1) != 0) return emptyList<OnlineScript>() to 0
    val data = root.optJSONObject("data") ?: return emptyList<OnlineScript>() to 0
    val arr = data.optJSONArray("list") ?: return emptyList<OnlineScript>() to 0
    val list = mutableListOf<OnlineScript>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val id = o.optLong("id", 0L)
        val name = o.optString("name").trim()
        if (id <= 0 || name.isEmpty()) continue
        // 实测 score 是评分总和的 10 倍、score_num 是评分人数，
        // 平均分 = score / (10 * score_num)，5 分制；没人评过是 0。
        val scoreNum = o.optLong("score_num", 0L)
        val rawScore = if (scoreNum > 0) {
            o.optDouble("score", 0.0) / (10.0 * scoreNum)
        } else {
            0.0
        }
        list += OnlineScript(
            id = id,
            name = name,
            author = o.optString("username").trim(),
            description = o.optString("description").trim(),
            totalInstall = o.optLong("total_install", 0L),
            score = rawScore.coerceIn(0.0, 5.0),
        )
    }
    return list to data.optInt("total", list.size)
}

/** 安装量大白话：22333 -> 2.2万。 */
fun formatInstallCount(count: Long): String = when {
    count <= 0 -> "还没人装"
    count < 10_000 -> "$count 人装过"
    else -> {
        val wan = count / 10_000.0
        val text = if (wan >= 100) {
            "${wan.toInt()}"
        } else {
            String.format("%.1f", wan).removeSuffix(".0")
        }
        "${text}万人装过"
    }
}
