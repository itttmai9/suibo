package app.shipinbofangqi.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsLogicTest {

    private fun item(
        title: String,
        size: Long = 0,
        date: Long = 0,
        folder: String = "DCIM/Camera",
        duration: Long = 60_000,
        id: String = title,
    ) = VideoItem(
        id = id, uriString = "content://$id", title = title,
        folderName = folder.substringAfterLast('/'), folderPath = folder,
        durationMs = duration, sizeBytes = size,
        width = 1920, height = 1080, dateAddedSec = date,
    )

    // ---------- 重命名 ----------

    @Test
    fun rename_okKeepsExtension() {
        val check = validateRename("新名字", "旧名字.mp4", listOf("别的.mp4"))
        assertEquals(RenameCheck.Ok("新名字.mp4"), check)
    }

    @Test
    fun rename_extensionTypedByUserNotDoubled() {
        val check = validateRename("新名字.mp4", "旧名字.mp4", emptyList())
        assertEquals(RenameCheck.Ok("新名字.mp4"), check)
    }

    @Test
    fun rename_rejectsEmptyIllegalAndDuplicate() {
        assertTrue(validateRename("  ", "a.mp4", emptyList()) is RenameCheck.Error)
        assertTrue(validateRename("a/b", "a.mp4", emptyList()) is RenameCheck.Error)
        assertTrue(validateRename("a:b", "a.mp4", emptyList()) is RenameCheck.Error)
        assertTrue(validateRename("a?b", "a.mp4", emptyList()) is RenameCheck.Error)
        assertTrue(
            validateRename("已有", "a.mp4", listOf("已有.mp4")) is RenameCheck.Error,
        )
        // 同名检查不分大小写
        assertTrue(
            validateRename("ABC", "a.mp4", listOf("abc.mp4")) is RenameCheck.Error,
        )
        // 和自己现在的名字一样
        assertTrue(validateRename("a", "a.mp4", emptyList()) is RenameCheck.Error)
    }

    @Test
    fun rename_noExtensionOriginal() {
        assertEquals(
            RenameCheck.Ok("新名字"),
            validateRename("新名字", "旧名字", emptyList()),
        )
    }

    // ---------- 隐藏文件夹 ----------

    @Test
    fun hiddenFolders_filterAndSubfolder() {
        val videos = listOf(
            item("1.mp4", folder = "DCIM/Camera"),
            item("2.mp4", folder = "DCIM/旅行"),
            item("3.mp4", folder = "DCIM/旅行/海边"),
            item("4.mp4", folder = "Download"),
        )
        val visible = filterHiddenFolders(videos, setOf("DCIM/旅行"))
        assertEquals(listOf("1.mp4", "4.mp4"), visible.map { it.title })
        assertTrue(isFolderHidden("DCIM/旅行/海边", setOf("DCIM/旅行")))
        assertFalse(isFolderHidden("DCIM/旅行2", setOf("DCIM/旅行")))
        assertEquals(videos, filterHiddenFolders(videos, emptySet()))
    }

    // ---------- 新视频判定 ----------

    @Test
    fun newVideos_firstTimeOnlyRecords() {
        assertEquals(emptyList<String>(), findNewVideoIds(null, listOf("a", "b")))
    }

    @Test
    fun newVideos_onlyUnseenReported() {
        assertEquals(
            listOf("c"),
            findNewVideoIds(setOf("a", "b"), listOf("a", "b", "c")),
        )
        assertEquals(
            emptyList<String>(),
            findNewVideoIds(setOf("a", "b"), listOf("a", "b")),
        )
    }

    // ---------- 播放列表 ----------

    @Test
    fun playlists_createRenameDelete() {
        var lists = createPlaylist(emptyList(), "1", "  周末看的 ", 100)
        assertEquals("周末看的", lists[0].name)
        lists = createPlaylist(lists, "2", "   ", 200)
        assertEquals(1, lists.size) // 空名字不建
        lists = renamePlaylist(lists, "1", "改个名")
        assertEquals("改个名", lists[0].name)
        lists = renamePlaylist(lists, "1", "  ")
        assertEquals("改个名", lists[0].name) // 空名字不改
        lists = deletePlaylist(lists, "1")
        assertTrue(lists.isEmpty())
    }

    @Test
    fun playlists_addDedupeRemoveMove() {
        var lists = createPlaylist(emptyList(), "1", "列表", 0)
        val a = item("a.mp4")
        val b = item("b.mp4")
        val c = item("c.mp4")
        val (afterAdd, added) = addToPlaylist(lists, "1", listOf(a, b, a))
        lists = afterAdd
        assertEquals(2, added)
        val (afterDup, addedDup) = addToPlaylist(lists, "1", listOf(a, c))
        lists = afterDup
        assertEquals(1, addedDup)
        assertEquals(
            listOf("a.mp4", "b.mp4", "c.mp4"),
            lists[0].items.map { it.title },
        )
        lists = moveInPlaylist(lists, "1", 2, 0)
        assertEquals(
            listOf("c.mp4", "a.mp4", "b.mp4"),
            lists[0].items.map { it.title },
        )
        // 越界移动不动
        lists = moveInPlaylist(lists, "1", 0, 9)
        assertEquals("c.mp4", lists[0].items[0].title)
        lists = removeFromPlaylist(lists, "1", b.id)
        assertEquals(listOf("c.mp4", "a.mp4"), lists[0].items.map { it.title })
    }

    @Test
    fun playlists_renameVideoInside() {
        var lists = createPlaylist(emptyList(), "1", "列表", 0)
        lists = addToPlaylist(lists, "1", listOf(item("a.mp4"))).first
        lists = renameInPlaylists(lists, "a.mp4", "新名.mp4")
        assertEquals("新名.mp4", lists[0].items[0].title)
    }

    // ---------- 清理器 ----------

    @Test
    fun cleaner_largeFilesSortedBySize() {
        val videos = listOf(
            item("小.mp4", size = 10),
            item("大.mp4", size = 1000),
            item("中.mp4", size = 500),
        )
        assertEquals(
            listOf("大.mp4", "中.mp4"),
            largeFiles(videos, 100).map { it.title },
        )
        assertTrue(largeFiles(videos, 2000).isEmpty())
    }

    @Test
    fun cleaner_duplicateGroupsSameSizeAndDuration() {
        val videos = listOf(
            item("a.mp4", size = 100, duration = 60_000, date = 10),
            item("a副本.mp4", size = 100, duration = 60_000, date = 20),
            item("a再副本.mp4", size = 100, duration = 60_000, date = 30),
            // 大小一样时长不同：不算重复
            item("b.mp4", size = 100, duration = 61_000, date = 40),
            // 时长为 0 的不判定，免得误判
            item("c.mp4", size = 200, duration = 0, date = 50),
            item("c副本.mp4", size = 200, duration = 0, date = 60),
            item("d.mp4", size = 300, duration = 10_000, date = 70),
        )
        val groups = duplicateGroups(videos)
        assertEquals(1, groups.size)
        val group = groups[0]
        assertEquals(3, group.videos.size)
        // 最新的一份排最前，建议保留
        assertEquals("a再副本.mp4", group.keepSuggestion.title)
        assertEquals(200L, group.wastedBytes)
    }

    @Test
    fun cleaner_watchedAt95Percent() {
        val videos = listOf(
            item("看完.mp4", duration = 100_000),
            item("看一半.mp4", duration = 100_000),
            item("没看.mp4", duration = 100_000),
        )
        val progress = mapOf(
            "看完.mp4" to ProgressRecord(videos[0], 96_000, 100_000, 1),
            "看一半.mp4" to ProgressRecord(videos[1], 50_000, 100_000, 1),
        )
        assertEquals(
            listOf("看完.mp4"),
            watchedVideos(videos, progress).map { it.title },
        )
    }

    // ---------- 提取音频参数 ----------

    @Test
    fun trim_parseSecondsInput() {
        assertEquals(90L, parseSecondsInput("90"))
        assertEquals(90L, parseSecondsInput("1:30"))
        assertEquals(3723L, parseSecondsInput("1:02:03"))
        assertNull(parseSecondsInput(""))
        assertNull(parseSecondsInput("abc"))
        assertNull(parseSecondsInput("1:99"))
        assertNull(parseSecondsInput("-5"))
    }

    @Test
    fun trim_validate() {
        assertNull(validateTrim(0, 60, 60))
        assertNull(validateTrim(10, 20, 60))
        assertTrue(validateTrim(20, 10, 60) != null)
        assertTrue(validateTrim(0, 61, 60) != null)
        assertTrue(validateTrim(60, 70, 60) != null)
        assertTrue(validateTrim(-1, 10, 60) != null)
    }

    @Test
    fun trim_outputName() {
        assertEquals("旅行.m4a", audioOutputName("旅行.mp4", 0, 60, 60))
        assertEquals(
            "旅行（0:10-0:20）.m4a",
            audioOutputName("旅行.mp4", 10, 20, 60),
        )
        // 非法字符换成下划线
        assertEquals("a_b.m4a", audioOutputName("a:b.mp4", 0, 60, 60))
    }

    // ---------- 投屏 SSDP / SOAP / Range ----------

    @Test
    fun cast_parseSsdpResponse() {
        val text = "HTTP/1.1 200 OK\r\n" +
            "CACHE-CONTROL: max-age=1800\r\n" +
            "LOCATION: http://192.168.1.10:49152/description.xml\r\n" +
            "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n" +
            "USN: uuid:1234::urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"
        val parsed = parseSsdpResponse(text)
        assertEquals("http://192.168.1.10:49152/description.xml", parsed?.location)
        assertTrue(parsed?.usn?.contains("uuid:1234") == true)
        assertNull(parseSsdpResponse("HTTP/1.1 200 OK\r\nST: x\r\n"))
        assertTrue(buildMSearch().contains("M-SEARCH"))
        assertTrue(buildMSearch().contains("MediaRenderer"))
    }

    @Test
    fun cast_parseDeviceDescription() {
        val xml = """
            <?xml version="1.0"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <friendlyName>客厅电视</friendlyName>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <controlURL>/upnp/control/avtransport</controlURL>
                  </service>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                    <controlURL>http://192.168.1.10:49152/upnp/control/render</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()
        val device = parseDeviceDescription(
            xml, "http://192.168.1.10:49152/description.xml",
        )
        assertEquals("客厅电视", device?.name)
        assertEquals(
            "http://192.168.1.10:49152/upnp/control/avtransport",
            device?.avTransportControlUrl,
        )
        assertEquals(
            "http://192.168.1.10:49152/upnp/control/render",
            device?.renderingControlUrl,
        )
        // 没有 AVTransport 的不是能投的设备
        assertNull(
            parseDeviceDescription(
                "<root><device><friendlyName>路由器</friendlyName></device></root>",
                "http://192.168.1.1/desc.xml",
            ),
        )
    }

    @Test
    fun cast_resolveUrl() {
        assertEquals(
            "http://tv:8080/ctrl",
            resolveUrl("http://tv:8080/desc.xml", "/ctrl"),
        )
        assertEquals(
            "http://tv:8080/upnp/ctrl",
            resolveUrl("http://tv:8080/upnp/desc.xml", "ctrl"),
        )
        assertEquals(
            "http://other/ctrl",
            resolveUrl("http://tv/desc.xml", "http://other/ctrl"),
        )
    }

    @Test
    fun cast_soapEnvelopeEscapes() {
        val soap = buildSoapEnvelope(
            "SetAVTransportURI",
            "urn:schemas-upnp-org:service:AVTransport:1",
            listOf(
                "InstanceID" to "0",
                "CurrentURI" to "http://192.168.1.2:9000/v.mp4?a=1&b=2",
            ),
        )
        assertTrue(soap.contains("<u:SetAVTransportURI"))
        assertTrue(soap.contains("a=1&amp;b=2"))
        assertTrue(soap.contains("<InstanceID>0</InstanceID>"))
        val didl = buildDidlMetadata("标题<1>", "http://x/v.mp4", "video/mp4")
        assertTrue(didl.contains("标题&lt;1&gt;"))
        assertTrue(didl.contains("protocolInfo=\"http-get:*:video/mp4:"))
    }

    @Test
    fun cast_parsePositionAndState() {
        val xml = """
            <s:Envelope><s:Body>
            <u:GetPositionInfoResponse>
              <TrackDuration>0:10:00</TrackDuration>
              <RelTime>0:01:23</RelTime>
            </u:GetPositionInfoResponse>
            </s:Body></s:Envelope>
        """.trimIndent()
        val pos = parsePositionInfo(xml)
        assertEquals(83L, pos.positionSec)
        assertEquals(600L, pos.durationSec)
        assertEquals("1:02:03", formatDlnaTime(3723))
        assertEquals(3723L, parseDlnaTime("1:02:03"))
        assertEquals(0L, parseDlnaTime("NOT_IMPLEMENTED"))
        assertEquals(
            "PLAYING",
            parseTransportState(
                "<CurrentTransportState>PLAYING</CurrentTransportState>",
            ),
        )
        assertEquals(
            42,
            parseVolume("<CurrentVolume>42</CurrentVolume>"),
        )
        assertEquals(-1, parseVolume("<nothing/>"))
    }

    @Test
    fun cast_rangeParsing() {
        assertNull(parseRangeHeader(null, 1000))
        assertNull(parseRangeHeader("", 1000))
        assertEquals(
            RangeResult(100, 199, true),
            parseRangeHeader("bytes=100-199", 1000),
        )
        assertEquals(
            RangeResult(100, 999, true),
            parseRangeHeader("bytes=100-", 1000),
        )
        assertEquals(
            RangeResult(500, 999, true),
            parseRangeHeader("bytes=-500", 1000),
        )
        // 超出文件大小的结束位置截到文件尾
        assertEquals(
            RangeResult(900, 999, true),
            parseRangeHeader("bytes=900-5000", 1000),
        )
        // 起点 beyond 文件：不可满足
        assertFalse(parseRangeHeader("bytes=1000-", 1000)!!.satisfiable)
        assertFalse(parseRangeHeader("bytes=200-100", 1000)!!.satisfiable)
    }

    @Test
    fun cast_mimeForExtension() {
        assertEquals("video/mp4", mimeForExtension("mp4"))
        assertEquals("video/x-matroska", mimeForExtension(".mkv"))
        assertEquals("video/mp4", mimeForExtension("unknown"))
    }
}
