package app.shipinbofangqi.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 脚本联网更新 + 在线脚本库的纯逻辑单测。
 * 脚本猫样本是 2027-01-01 实测返回裁剪的（只留用到的字段）。
 * 用 Robolectric 是因为解析脚本猫返回用了 org.json。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScriptOnlineTest {

    // ---- 元数据解析：@updateURL / @downloadURL / @author ----

    @Test
    fun parse_updateAndDownloadUrl_separately() {
        val meta = parseUserScriptMeta(
            """
            // ==UserScript==
            // @name         XVideos 一键下载
            // @namespace    local.xvideos.downloader
            // @version      3.9.18
            // @author       Muse
            // @match        *://*.xvideos.com/*
            // @updateURL    https://raw.githubusercontent.com/itttmai9/suibo/main/userscript/xvideos-downloader-suibo.user.js
            // @downloadURL  https://example.com/dl.user.js
            // ==/UserScript==
            console.log(1);
            """.trimIndent()
        )!!
        assertEquals("Muse", meta.author)
        assertEquals(
            "https://raw.githubusercontent.com/itttmai9/suibo/main/userscript/" +
                "xvideos-downloader-suibo.user.js",
            meta.updateUrl,
        )
        assertEquals("https://example.com/dl.user.js", meta.downloadUrl)
        // 更新优先用 @updateURL
        assertEquals(meta.updateUrl, meta.effectiveUpdateUrl)
    }

    @Test
    fun parse_onlyDownloadUrl_usedForUpdate() {
        val meta = parseUserScriptMeta(
            """
            // ==UserScript==
            // @name 测试脚本
            // @version 1.0
            // @downloadURL https://example.com/a.user.js
            // ==/UserScript==
            """.trimIndent()
        )!!
        assertEquals("", meta.updateUrl)
        assertEquals("https://example.com/a.user.js", meta.effectiveUpdateUrl)
    }

    @Test
    fun parse_noUpdateUrl_empty() {
        val meta = parseUserScriptMeta(
            "// ==UserScript==\n// @name 测试脚本\n// ==/UserScript==\n"
        )!!
        assertEquals("", meta.effectiveUpdateUrl)
        assertEquals("", meta.author)
    }

    // ---- 版本比较 ----

    @Test
    fun compareVersions_numericSegments() {
        assertTrue(compareScriptVersions("3.9.18", "3.9.17") > 0)
        assertTrue(compareScriptVersions("3.9.17", "3.9.18") < 0)
        assertEquals(0, compareScriptVersions("3.9.18", "3.9.18"))
        assertTrue(compareScriptVersions("1.10", "1.9") > 0)
        assertTrue(compareScriptVersions("2.0", "1.99.99") > 0)
        assertEquals(0, compareScriptVersions("1.0", "1.0.0"))
        assertTrue(compareScriptVersions("20231121.2", "20231121.1") > 0)
        assertTrue(compareScriptVersions("1.0", "") > 0)
        assertTrue(compareScriptVersions("", "1.0") < 0)
        assertEquals(0, compareScriptVersions("", ""))
        assertTrue(compareScriptVersions("1.0-beta", "1.0-alpha") > 0)
    }

    // ---- https 校验 ----

    @Test
    fun httpsOnly() {
        assertTrue(isHttpsScriptUrl("https://example.com/a.user.js"))
        assertTrue(isHttpsScriptUrl("HTTPS://example.com/a.user.js"))
        assertTrue(isHttpsScriptUrl("  https://example.com/a.user.js  "))
        assertFalse(isHttpsScriptUrl("http://example.com/a.user.js"))
        assertFalse(isHttpsScriptUrl("ftp://example.com/a.user.js"))
        assertFalse(isHttpsScriptUrl("//example.com/a.user.js"))
        assertFalse(isHttpsScriptUrl(""))
    }

    @Test
    fun fetchHttp_rejectedBeforeNetwork() {
        val e = runCatching { fetchHttpsText("http://example.com/a.user.js") }
            .exceptionOrNull()
        assertTrue(e is ScriptFetchException)
        assertTrue(e!!.message!!.contains("https"))
    }

    // ---- 下载内容校验 ----

    private fun scriptCode(name: String, version: String) =
        "// ==UserScript==\n// @name $name\n// @version $version\n" +
            "// @match *://example.com/*\n// ==/UserScript==\nconsole.log(1);"

    @Test
    fun validate_ok() {
        val v = validateDownloadedScript(scriptCode("测试脚本", "1.1"))
        assertTrue(v is ScriptValidation.Ok)
        assertEquals("测试脚本", (v as ScriptValidation.Ok).meta.name)
    }

    @Test
    fun validate_rejectsNonScript() {
        assertTrue(validateDownloadedScript("") is ScriptValidation.Err)
        assertTrue(validateDownloadedScript("<html>404</html>") is ScriptValidation.Err)
        assertTrue(
            validateDownloadedScript("// ==UserScript==\n// @version 1.0\n// ==/UserScript==")
                is ScriptValidation.Err
        )
    }

    @Test
    fun validate_rejectsNameMismatch() {
        val v = validateDownloadedScript(scriptCode("别的脚本", "9.9"), expectedName = "测试脚本")
        assertTrue(v is ScriptValidation.Err)
    }

    // ---- 检查更新比对 ----

    @Test
    fun evaluateUpdate_availableUpToDateFailed() {
        val current = UserScriptMeta(name = "测试脚本", version = "1.0")
        val available = evaluateScriptUpdate(current, scriptCode("测试脚本", "1.1"))
        assertTrue(available is ScriptUpdateCheck.Available)
        assertEquals("1.1", (available as ScriptUpdateCheck.Available).meta.version)

        assertTrue(
            evaluateScriptUpdate(current, scriptCode("测试脚本", "1.0"))
                is ScriptUpdateCheck.UpToDate
        )
        assertTrue(
            evaluateScriptUpdate(current, scriptCode("测试脚本", "0.9"))
                is ScriptUpdateCheck.UpToDate
        )
        // 名字对不上：不算有更新，直接失败
        assertTrue(
            evaluateScriptUpdate(current, scriptCode("别的脚本", "9.9"))
                is ScriptUpdateCheck.Failed
        )
        assertTrue(
            evaluateScriptUpdate(current, "不是脚本") is ScriptUpdateCheck.Failed
        )
    }

    @Test
    fun checkOnline_noUrlAndHttp_doNotFetch() {
        assertEquals(
            ScriptUpdateCheck.NoUpdateUrl,
            checkScriptUpdateOnline(UserScriptMeta(name = "测试脚本", version = "1.0")),
        )
        val http = checkScriptUpdateOnline(
            UserScriptMeta(
                name = "测试脚本",
                version = "1.0",
                updateUrl = "http://example.com/a.user.js",
            )
        )
        assertTrue(http is ScriptUpdateCheck.NotHttps)
    }

    // ---- 脚本猫返回解析（实测样本裁剪） ----

    @Test
    fun parseScriptCat_realSample() {
        // 2027-01-01 实测 https://scriptcat.org/api/v2/scripts?keyword=youtube
        val json = """{"code":0,"msg":"success","data":{"list":[""" +
            """{"id":6345,"name":"YouTube™ Classic 📺 — (Remove rounded design + """ +
            """Return YouTube dislikes)","username":"adamlui",""" +
            """"description":"Reverts YouTube to its classic design",""" +
            """"total_install":22333,"today_install":56,"score":0,"score_num":0},""" +
            """{"id":367,"name":"OCS 网课助手","username":"言小溪enncy",""" +
            """"description":"网课助手","total_install":9206196,""" +
            """"today_install":1000,"score":2760,"score_num":59}""" +
            """],"total":131}}"""
        val (list, total) = parseScriptCatList(json)
        assertEquals(131, total)
        assertEquals(2, list.size)
        assertEquals(6345L, list[0].id)
        assertEquals("adamlui", list[0].author)
        assertEquals(22333L, list[0].totalInstall)
        assertEquals(0.0, list[0].score, 0.001)
        assertEquals(
            "https://scriptcat.org/scripts/code/6345/script.user.js",
            list[0].codeUrl,
        )
        // score 是总和的 10 倍：2760 / (10*59) ≈ 4.68
        assertEquals(4.68, list[1].score, 0.01)
    }

    @Test
    fun parseScriptCat_garbageReturnsEmpty() {
        assertEquals(0, parseScriptCatList("不是 json").first.size)
        assertEquals(0, parseScriptCatList("""{"code":1,"data":{}}""").first.size)
        assertEquals(0, parseScriptCatList("""{"code":0,"data":{"list":[],"total":0}}""").second)
        // 没 id / 没名字的条目跳过
        val (list, _) = parseScriptCatList(
            """{"code":0,"data":{"list":[{"id":0,"name":"x"},{"id":5,"name":""}],""" +
                """"total":2}}"""
        )
        assertEquals(0, list.size)
    }

    @Test
    fun scriptCatUrls() {
        assertEquals(
            "https://scriptcat.org/api/v2/scripts?sort=today_download&page=1&size=20",
            scriptCatHotUrl(1),
        )
        assertTrue(scriptCatSearchUrl("视频 下载", 2).contains("page=2"))
        assertTrue(scriptCatSearchUrl("视频 下载", 2).startsWith("https://scriptcat.org/"))
        assertFalse(scriptCatSearchUrl("a b", 1).contains("a b"))
    }

    @Test
    fun formatInstallCount_plain() {
        assertEquals("还没人装", formatInstallCount(0))
        assertEquals("56 人装过", formatInstallCount(56))
        assertEquals("2.2万人装过", formatInstallCount(22333))
        assertEquals("920万人装过", formatInstallCount(9206196))
    }
}
