package app.shipinbofangqi.player

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.DatagramPacket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 投屏（DLNA）：在局域网里找电视（SSDP），把手机里的视频通过
 * 本地 HTTP 服务暴露给电视，再用 SOAP 指令控制播放。
 * 隐私空间的文件不投屏。投屏结束关掉本地服务。
 */

private const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
private const val RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl:1"

/** 这个视频能不能投屏：隐私空间和演示假数据不行。 */
fun castBlockReason(item: VideoItem): String? = when {
    item.id.startsWith("vault:") || item.folderPath == "vault" ->
        "隐私空间里的文件不能投屏"
    item.uriString.startsWith("demo://") -> "演示视频不能投屏"
    item.uriString.startsWith("http://") || item.uriString.startsWith("https://") ->
        null // 网络地址可以直接把网址给电视
    else -> null
}

// ---------- 找电视（SSDP） ----------

/**
 * 在局域网里搜索支持 DLNA 的电视/盒子，约等 4 秒。
 * 找不到返回空列表（调用方给用户提示检查同一 WiFi）。
 */
suspend fun discoverDlnaDevices(context: Context): List<DlnaDevice> =
    withContext(Dispatchers.IO) {
        val wifi = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("suibo-cast")?.apply {
            setReferenceCounted(false)
        }
        runCatching { lock?.acquire() }
        try {
            val locations = linkedSetOf<String>()
            runCatching {
                MulticastSocket().use { socket ->
                    socket.soTimeout = 500
                    val group = InetAddress.getByName("239.255.255.250")
                    val message = buildMSearch().toByteArray(Charsets.UTF_8)
                    // 发两遍，局域网丢包常见
                    repeat(2) {
                        socket.send(
                            DatagramPacket(message, message.size, group, 1900),
                        )
                    }
                    val deadline = System.currentTimeMillis() + 4000
                    val buffer = ByteArray(8192)
                    while (System.currentTimeMillis() < deadline) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        try {
                            socket.receive(packet)
                        } catch (e: Exception) {
                            continue // 超时，继续等到截止
                        }
                        val text = String(
                            packet.data, 0, packet.length, Charsets.UTF_8,
                        )
                        parseSsdpResponse(text)?.let { locations += it.location }
                    }
                }
            }
            // 拉每台设备的描述，确认是能播视频的电视
            val devices = mutableListOf<DlnaDevice>()
            for (location in locations) {
                val xml = fetchText(location) ?: continue
                val device = parseDeviceDescription(xml, location) ?: continue
                if (devices.none {
                        it.avTransportControlUrl == device.avTransportControlUrl
                    }
                ) {
                    devices += device
                }
            }
            devices.sortedBy { it.name }
        } finally {
            runCatching { if (lock?.isHeld == true) lock.release() }
        }
    }

private fun fetchText(url: String): String? = runCatching {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.connectTimeout = 3000
    conn.readTimeout = 3000
    conn.requestMethod = "GET"
    try {
        if (conn.responseCode !in 200..299) return@runCatching null
        conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        conn.disconnect()
    }
}.getOrNull()

// ---------- 给电视发指令（SOAP） ----------

/** 发一条 SOAP 指令，成功返回回复 XML，失败返回 null。 */
private fun soapCall(
    controlUrl: String,
    serviceType: String,
    action: String,
    args: List<Pair<String, String>>,
): String? = runCatching {
    val body = buildSoapEnvelope(action, serviceType, args)
        .toByteArray(Charsets.UTF_8)
    val conn = URL(controlUrl).openConnection() as HttpURLConnection
    conn.connectTimeout = 5000
    conn.readTimeout = 5000
    conn.requestMethod = "POST"
    conn.doOutput = true
    conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
    conn.setRequestProperty("SOAPAction", "\"$serviceType#$action\"")
    conn.setRequestProperty("Content-Length", body.size.toString())
    try {
        conn.outputStream.use { it.write(body) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        if (code in 200..299) text ?: "" else null
    } finally {
        conn.disconnect()
    }
}.getOrNull()

/** 本机在局域网里的地址（给电视拼视频网址用）。 */
fun localLanAddress(): String? = runCatching {
    val interfaces = NetworkInterface.getNetworkInterfaces()
    var fallback: String? = null
    while (interfaces.hasMoreElements()) {
        val iface = interfaces.nextElement()
        if (!iface.isUp || iface.isLoopback) continue
        val addresses = iface.inetAddresses
        while (addresses.hasMoreElements()) {
            val addr = addresses.nextElement()
            if (addr is Inet4Address && addr.isSiteLocalAddress) {
                val host = addr.hostAddress ?: continue
                // 优先 WiFi 网段，避开热点/虚拟网卡的 192.168.43/49 等也行
                if (iface.name.startsWith("wlan")) return@runCatching host
                if (fallback == null) fallback = host
            }
        }
    }
    fallback
}.getOrNull()

// ---------- 本地 HTTP 文件服务 ----------

/**
 * 把一个本地视频以 http 暴露给电视：随机端口、随机路径，
 * 支持 Range（电视拖进度要用）。stop() 后立刻关。
 */
class CastHttpServer(
    private val context: Context,
    private val item: VideoItem,
) {
    private val token = UUID.randomUUID().toString().replace("-", "")
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var thread: Thread? = null

    val extension: String =
        item.title.substringAfterLast('.', "mp4").lowercase()
            .filter { it.isLetterOrDigit() }.ifEmpty { "mp4" }

    /** 启动服务，返回给电视的完整网址；起不来返回 null。 */
    fun start(): String? {
        val ip = localLanAddress() ?: return null
        val socket = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(0))
            }
        }.getOrNull() ?: return null
        serverSocket = socket
        running.set(true)
        thread = Thread({
            while (running.get()) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    break
                }
                Thread({ handle(client) }).apply { isDaemon = true }.start()
            }
        }, "suibo-cast-http").apply { isDaemon = true }
        thread?.start()
        return "http://$ip:${socket.localPort}/video/$token.$extension"
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        thread = null
    }

    private fun fileSize(): Long {
        if (item.sizeBytes > 0) return item.sizeBytes
        if (item.filePath.isNotEmpty()) {
            val f = File(item.filePath)
            if (f.exists()) return f.length()
        }
        return runCatching {
            context.contentResolver
                .openAssetFileDescriptor(Uri.parse(item.uriString), "r")
                ?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun openStreamAt(offset: Long): InputStream? {
        if (item.filePath.isNotEmpty()) {
            val f = File(item.filePath)
            if (f.exists()) {
                val raf = RandomAccessFile(f, "r")
                raf.seek(offset)
                return object : InputStream() {
                    override fun read(): Int = raf.read()
                    override fun read(b: ByteArray, off: Int, len: Int): Int =
                        raf.read(b, off, len)
                    override fun close() = raf.close()
                }
            }
        }
        val input = context.contentResolver
            .openInputStream(Uri.parse(item.uriString)) ?: return null
        var remaining = offset
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped <= 0) {
                if (input.read() == -1) break
                remaining--
            } else {
                remaining -= skipped
            }
        }
        return input
    }

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 15000
            val input = BufferedInputStream(client.getInputStream())
            val output = BufferedOutputStream(client.getOutputStream())
            // 读请求头（到空行为止）
            val headerText = StringBuilder()
            var lastFour = 0
            while (headerText.length < 16384) {
                val b = input.read()
                if (b == -1) break
                headerText.append(b.toChar())
                lastFour = (lastFour shl 8) or b
                if (headerText.endsWith("\r\n\r\n")) break
            }
            val lines = headerText.toString().split("\r\n")
            val requestLine = lines.firstOrNull() ?: ""
            val method = requestLine.substringBefore(' ').uppercase()
            val path = requestLine.split(' ').getOrNull(1) ?: ""
            var rangeHeader: String? = null
            for (line in lines.drop(1)) {
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(':').trim()
                }
            }
            if (!path.startsWith("/video/$token")) {
                writeResponse(output, 404, "Not Found", emptyMap(), null, 0)
                return
            }
            val total = fileSize()
            val mime = item.mimeType.ifEmpty { mimeForExtension(extension) }
            val baseHeaders = linkedMapOf(
                "Content-Type" to mime,
                "Accept-Ranges" to "bytes",
                "transferMode.dlna.org" to "Streaming",
                "contentFeatures.dlna.org" to
                    "DLNA.ORG_OP=01;DLNA.ORG_CI=0;" +
                    "DLNA.ORG_FLAGS=01700000000000000000000000000000",
            )
            if (total <= 0) {
                // 大小不知道就整段发（拖进度可能不行，但能播）
                if (method == "HEAD") {
                    writeResponse(output, 200, "OK", baseHeaders, null, 0)
                } else {
                    val stream = openStreamAt(0)
                    if (stream == null) {
                        writeResponse(output, 500, "Error", emptyMap(), null, 0)
                    } else {
                        stream.use {
                            writeResponse(output, 200, "OK", baseHeaders, it, -1)
                        }
                    }
                }
                return
            }
            val range = parseRangeHeader(rangeHeader, total)
            when {
                range != null && !range.satisfiable -> {
                    baseHeaders["Content-Range"] = "bytes */$total"
                    writeResponse(
                        output, 416, "Range Not Satisfiable", baseHeaders, null, 0,
                    )
                }
                range != null -> {
                    val length = range.endInclusive - range.start + 1
                    baseHeaders["Content-Range"] =
                        "bytes ${range.start}-${range.endInclusive}/$total"
                    if (method == "HEAD") {
                        writeResponse(
                            output, 206, "Partial Content", baseHeaders, null, length,
                        )
                    } else {
                        val stream = openStreamAt(range.start)
                        if (stream == null) {
                            writeResponse(output, 500, "Error", emptyMap(), null, 0)
                        } else {
                            stream.use {
                                writeResponse(
                                    output, 206, "Partial Content",
                                    baseHeaders, it, length,
                                )
                            }
                        }
                    }
                }
                else -> {
                    if (method == "HEAD") {
                        writeResponse(output, 200, "OK", baseHeaders, null, total)
                    } else {
                        val stream = openStreamAt(0)
                        if (stream == null) {
                            writeResponse(output, 500, "Error", emptyMap(), null, 0)
                        } else {
                            stream.use {
                                writeResponse(output, 200, "OK", baseHeaders, it, total)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // 电视断开连接很常见，忽略
        } finally {
            runCatching { client.close() }
        }
    }

    private fun writeResponse(
        output: OutputStream,
        code: Int,
        message: String,
        headers: Map<String, String>,
        body: InputStream?,
        contentLength: Long,
    ) {
        val head = StringBuilder()
        head.append("HTTP/1.1 $code $message\r\n")
        for ((key, value) in headers) head.append("$key: $value\r\n")
        if (contentLength >= 0) head.append("Content-Length: $contentLength\r\n")
        head.append("Connection: close\r\n\r\n")
        output.write(head.toString().toByteArray(Charsets.US_ASCII))
        if (body != null) {
            val buffer = ByteArray(64 * 1024)
            var remaining = contentLength
            while (true) {
                val toRead = if (remaining in 1..buffer.size.toLong()) {
                    remaining.toInt()
                } else {
                    buffer.size
                }
                val read = body.read(buffer, 0, toRead)
                if (read <= 0) break
                output.write(buffer, 0, read)
                if (remaining > 0) {
                    remaining -= read
                    if (remaining <= 0) break
                }
            }
        }
        output.flush()
    }
}

// ---------- 投屏会话 ----------

/**
 * 一次投屏：队列 + 当前第几个 + 本地服务。
 * 播完一个自动推下一个（轮询电视状态发现停了且接近结尾）。
 */
class CastSession(
    private val context: Context,
    val device: DlnaDevice,
    private val queue: List<VideoItem>,
    startIndex: Int,
) {
    var index by mutableIntStateOf(startIndex.coerceIn(0, maxOf(0, queue.lastIndex)))
        private set
    val current: VideoItem? get() = queue.getOrNull(index)
    val queueSize: Int get() = queue.size

    private var server: CastHttpServer? = null
    private var stopped = false

    /** 把当前视频推给电视并开始播。成功返回 true。 */
    suspend fun pushCurrent(): Boolean = withContext(Dispatchers.IO) {
        val item = current ?: return@withContext false
        server?.stop()
        server = null
        val url = if (item.uriString.startsWith("http://") ||
            item.uriString.startsWith("https://")
        ) {
            item.uriString
        } else {
            val httpServer = CastHttpServer(context.applicationContext, item)
            val started = httpServer.start() ?: return@withContext false
            server = httpServer
            started
        }
        val mime = item.mimeType.ifEmpty {
            mimeForExtension(item.title.substringAfterLast('.', "mp4"))
        }
        val setUri = soapCall(
            device.avTransportControlUrl, AV_TRANSPORT, "SetAVTransportURI",
            listOf(
                "InstanceID" to "0",
                "CurrentURI" to url,
                "CurrentURIMetaData" to buildDidlMetadata(
                    displayVideoTitle(item.title, item.folderName), url, mime,
                ),
            ),
        ) ?: return@withContext false
        delay(300)
        soapCall(
            device.avTransportControlUrl, AV_TRANSPORT, "Play",
            listOf("InstanceID" to "0", "Speed" to "1"),
        ) != null
    }

    suspend fun play(): Boolean = withContext(Dispatchers.IO) {
        soapCall(
            device.avTransportControlUrl, AV_TRANSPORT, "Play",
            listOf("InstanceID" to "0", "Speed" to "1"),
        ) != null
    }

    suspend fun pause(): Boolean = withContext(Dispatchers.IO) {
        soapCall(
            device.avTransportControlUrl, AV_TRANSPORT, "Pause",
            listOf("InstanceID" to "0"),
        ) != null
    }

    suspend fun seekTo(positionSec: Long): Boolean = withContext(Dispatchers.IO) {
        soapCall(
            device.avTransportControlUrl, AV_TRANSPORT, "Seek",
            listOf(
                "InstanceID" to "0",
                "Unit" to "REL_TIME",
                "Target" to formatDlnaTime(positionSec),
            ),
        ) != null
    }

    suspend fun position(): CastPosition = withContext(Dispatchers.IO) {
        val xml = soapCall(
            device.avTransportControlUrl, AV_TRANSPORT, "GetPositionInfo",
            listOf("InstanceID" to "0"),
        ) ?: return@withContext CastPosition(0, 0)
        parsePositionInfo(xml)
    }

    suspend fun transportState(): String = withContext(Dispatchers.IO) {
        val xml = soapCall(
            device.avTransportControlUrl, AV_TRANSPORT, "GetTransportInfo",
            listOf("InstanceID" to "0"),
        ) ?: return@withContext ""
        parseTransportState(xml)
    }

    suspend fun volume(): Int = withContext(Dispatchers.IO) {
        if (device.renderingControlUrl.isEmpty()) return@withContext -1
        val xml = soapCall(
            device.renderingControlUrl, RENDERING_CONTROL, "GetVolume",
            listOf("InstanceID" to "0", "Channel" to "Master"),
        ) ?: return@withContext -1
        parseVolume(xml)
    }

    suspend fun setVolume(value: Int): Boolean = withContext(Dispatchers.IO) {
        if (device.renderingControlUrl.isEmpty()) return@withContext false
        soapCall(
            device.renderingControlUrl, RENDERING_CONTROL, "SetVolume",
            listOf(
                "InstanceID" to "0",
                "Channel" to "Master",
                "DesiredVolume" to value.coerceIn(0, 100).toString(),
            ),
        ) != null
    }

    /** 下一个/上一个，推成功返回 true，没有了返回 false。 */
    suspend fun next(): Boolean {
        if (index >= queue.lastIndex) return false
        index++
        return pushCurrent()
    }

    suspend fun previous(): Boolean {
        if (index <= 0) return false
        index--
        return pushCurrent()
    }

    /** 停止投屏：告诉电视停，关掉本地服务。 */
    suspend fun stop() {
        if (stopped) return
        stopped = true
        withContext(Dispatchers.IO) {
            soapCall(
                device.avTransportControlUrl, AV_TRANSPORT, "Stop",
                listOf("InstanceID" to "0"),
            )
        }
        server?.stop()
        server = null
    }

    fun closeServerOnly() {
        server?.stop()
        server = null
    }
}

// ---------- 投屏界面 ----------

/**
 * 投屏：先找电视 -> 选一台 -> 控制播放。
 * queue 是要投的队列（单个视频就是只有一个），startIndex 从第几个开始。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CastDialog(
    queue: List<VideoItem>,
    startIndex: Int = 0,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(true) }
    var devices by remember { mutableStateOf<List<DlnaDevice>>(emptyList()) }
    var session by remember { mutableStateOf<CastSession?>(null) }
    var connecting by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf("") }

    val firstItem = queue.getOrNull(startIndex)
    val blockReason = firstItem?.let { castBlockReason(it) }

    fun search() {
        searching = true
        errorText = ""
        scope.launch {
            devices = discoverDlnaDevices(context)
            searching = false
        }
    }

    LaunchedEffect(Unit) {
        if (blockReason == null) search() else searching = false
    }

    // 关掉界面时停投屏、关本地服务
    val latestSession by rememberUpdatedState(session)
    DisposableEffect(Unit) {
        onDispose {
            val current = latestSession
            if (current != null) {
                // 界面已经没了，用独立协程把停止指令发出去
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                    runCatching { current.stop() }
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val active = session
            when {
                blockReason != null -> Column(Modifier.fillMaxSize()) {
                    CastHeader(title = "投屏", onBack = onDismiss)
                    EmptyState(
                        icon = AppIcons.Lock,
                        title = blockReason,
                        subtitle = "换一个普通视频再投屏",
                    )
                }
                active != null -> CastControl(
                    session = active,
                    onStop = {
                        scope.launch { active.stop() }
                        session = null
                        onDismiss()
                    },
                    onBack = onDismiss,
                )
                else -> Column(Modifier.fillMaxSize()) {
                    CastHeader(title = "投屏到电视", onBack = onDismiss) {
                        IconButton(onClick = { search() }, enabled = !searching) {
                            Icon(AppIcons.Refresh, contentDescription = "重新搜索")
                        }
                    }
                    if (firstItem != null) {
                        Text(
                            displayVideoTitle(firstItem.title, firstItem.folderName),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                    }
                    when {
                        searching -> Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            LoadingIndicator(Modifier.size(52.dp))
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "正在找电视…",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                "手机和电视要在同一个 WiFi 下",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        devices.isEmpty() -> Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            EmptyState(
                                icon = AppIcons.Globe,
                                title = "没找到电视",
                                subtitle = "确认电视开着、和手机连同一个 WiFi，" +
                                    "电视的投屏/DLNA 功能打开了，再点右上角重新搜索",
                            )
                        }
                        else -> LazyColumn(
                            Modifier.fillMaxSize()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(devices, key = { it.avTransportControlUrl }) { device ->
                                Card(
                                    modifier = Modifier.fillMaxWidth().clickable(
                                        enabled = connecting == null,
                                    ) {
                                        connecting = device.name
                                        errorText = ""
                                        scope.launch {
                                            val newSession = CastSession(
                                                context, device, queue, startIndex,
                                            )
                                            val ok = newSession.pushCurrent()
                                            connecting = null
                                            if (ok) {
                                                session = newSession
                                            } else {
                                                newSession.closeServerOnly()
                                                errorText =
                                                    "连不上「${device.name}」，或电视不认这个视频格式，换一台或换个视频试试"
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(20.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surface,
                                    ),
                                    elevation = CardDefaults.cardElevation(
                                        defaultElevation = 0.dp,
                                    ),
                                ) {
                                    Row(
                                        Modifier.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            AppIcons.Globe,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(28.dp),
                                        )
                                        Spacer(Modifier.width(14.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                device.name,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                if (connecting == device.name) {
                                                    "正在连接…"
                                                } else {
                                                    "点一下开始投屏"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme
                                                    .onSurfaceVariant,
                                            )
                                        }
                                        if (connecting == device.name) {
                                            LoadingIndicator(Modifier.size(24.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (errorText.isNotEmpty()) {
                        Text(
                            errorText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CastHeader(
    title: String,
    onBack: () -> Unit,
    actions: @Composable () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(AppIcons.ArrowBack, contentDescription = "返回")
        }
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.weight(1f),
        )
        actions()
    }
}

@Composable
private fun CastControl(
    session: CastSession,
    onStop: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf(true) }
    var positionSec by remember { mutableLongStateOf(0L) }
    var durationSec by remember {
        mutableLongStateOf((session.current?.durationMs ?: 0L) / 1000)
    }
    var volume by remember { mutableIntStateOf(-1) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubValue by remember { mutableStateOf(0f) }
    var wasPlaying by remember { mutableStateOf(false) }
    var finishedNotified by remember { mutableStateOf(false) }

    // 每秒问电视播到哪了；播完自动推下一个
    LaunchedEffect(session, session.index) {
        wasPlaying = false
        finishedNotified = false
        volume = session.volume()
        while (true) {
            val pos = session.position()
            if (!scrubbing) positionSec = pos.positionSec
            if (pos.durationSec > 0) durationSec = pos.durationSec
            val state = session.transportState()
            when (state) {
                "PLAYING" -> {
                    playing = true
                    wasPlaying = true
                }
                "PAUSED_PLAYBACK" -> playing = false
                "STOPPED", "NO_MEDIA_PRESENT" -> {
                    playing = false
                    // 播过又停了、且接近结尾：当作播完了
                    val nearEnd = durationSec <= 0 ||
                        positionSec >= durationSec - 3
                    if (wasPlaying && nearEnd && !finishedNotified) {
                        finishedNotified = true
                        if (session.index < session.queueSize - 1) {
                            val ok = session.next()
                            if (!ok) {
                                Toast.makeText(
                                    context, "下一个没推上去", Toast.LENGTH_SHORT,
                                ).show()
                            }
                        } else {
                            Toast.makeText(
                                context, "投屏播完了", Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
            }
            delay(1000)
        }
    }

    Column(Modifier.fillMaxSize()) {
        CastHeader(title = "正在投屏", onBack = onBack)
        Column(
            Modifier.padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                session.device.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                session.current?.let {
                    displayVideoTitle(it.title, it.folderName)
                } ?: "",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (session.queueSize > 1) {
                Text(
                    "第 ${session.index + 1} / ${session.queueSize} 个",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(12.dp))
            if (durationSec > 0) {
                Slider(
                    value = if (scrubbing) scrubValue else positionSec.toFloat(),
                    onValueChange = {
                        scrubbing = true
                        scrubValue = it
                    },
                    onValueChangeFinished = {
                        val target = scrubValue.toLong()
                        positionSec = target
                        scrubbing = false
                        scope.launch {
                            if (!session.seekTo(target)) {
                                Toast.makeText(
                                    context, "这台电视不支持拖进度",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                    valueRange = 0f..durationSec.toFloat().coerceAtLeast(1f),
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        formatDuration(positionSec * 1000),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        formatDuration(durationSec * 1000),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    "已播 ${formatDuration(positionSec * 1000)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        scope.launch {
                            if (!session.previous()) {
                                Toast.makeText(
                                    context, "已经是第一个了", Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                    enabled = session.index > 0,
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(
                        AppIcons.Previous, contentDescription = "上一个",
                        Modifier.size(30.dp),
                    )
                }
                Spacer(Modifier.width(16.dp))
                Button(
                    onClick = {
                        scope.launch {
                            val ok = if (playing) session.pause() else session.play()
                            if (ok) playing = !playing
                        }
                    },
                    modifier = Modifier.size(width = 120.dp, height = 56.dp),
                ) {
                    Icon(
                        if (playing) AppIcons.Pause else AppIcons.Play,
                        contentDescription = null,
                        Modifier.size(26.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (playing) "暂停" else "播放")
                }
                Spacer(Modifier.width(16.dp))
                IconButton(
                    onClick = {
                        scope.launch {
                            if (!session.next()) {
                                Toast.makeText(
                                    context, "已经是最后一个了", Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                    enabled = session.index < session.queueSize - 1,
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(
                        AppIcons.Next, contentDescription = "下一个",
                        Modifier.size(30.dp),
                    )
                }
            }
            if (volume >= 0) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        AppIcons.Volume, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(10.dp))
                    Slider(
                        value = volume.toFloat(),
                        onValueChange = { volume = it.toInt() },
                        onValueChangeFinished = {
                            scope.launch { session.setVolume(volume) }
                        },
                        valueRange = 0f..100f,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "$volume",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.width(36.dp),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) {
                Text("停止投屏")
            }
            Text(
                "投屏时手机别锁屏太久、别关随播；关掉这个页面投屏也会停。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 只有一个视频时的投屏入口（行菜单用）。 */
@Composable
fun CastSingleDialog(item: VideoItem, onDismiss: () -> Unit) {
    CastDialog(queue = listOf(item), startIndex = 0, onDismiss = onDismiss)
}

/** 列表为空时的小提示框（别处复用）。 */
@Composable
fun CastUnavailableDialog(message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("投不了屏") },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("知道了") }
        },
    )
}
