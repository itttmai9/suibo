package app.shipinbofangqi.player

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 隐私空间：真移动 + 真加密。
 *
 * 原理（大白话）：保险箱有一把随机生成的钥匙（vaultKey，32 字节）。
 * 文件都用这把钥匙分块加密（AES-GCM，每块 256KB，块之间互不影响，
 * 所以视频可以拖进度、随机读，不用先把整个文件解密出来）。
 * 密码本身不直接加密文件：密码经过慢速推导（PBKDF2，21 万轮）变成
 * 另一把钥匙，把保险箱钥匙包起来存着；指纹解锁则是用系统钥匙串
 * （Android Keystore，指纹验证后才能用）把同一把保险箱钥匙再包一份。
 * 改密码只是换个包法，文件不用重新加密。
 *
 * 文件名、大小、时长、原位置等信息（加密清单）也加密存。
 * 加密文件和加密清单都放在公共「下载/随播」文件夹里（.suiboenc，
 * 文件名是随机编号、不露标题），卸载重装后输原密码就能认领回来；
 * 私有目录只留指纹包裹、试错计数、操作记录 journal 和明文临时文件。
 * journal.json 是明文，里面只有操作记录（编号、临时文件名、
 * 原文件地址，下载待存入的还带文件名），用来在中断/崩溃后恢复，
 * 不丢文件。明文临时文件只出现在：音乐/图片打开时解密到私有目录的
 * 临时文件、生成封面时的一次性临时文件，锁定时全部删掉。
 */

enum class VaultKind { VIDEO, MUSIC, IMAGE, FILE }

data class VaultEntry(
    val id: String, val name: String, val kind: VaultKind,
    val sizeBytes: Long, val durationMs: Long = 0, val width: Int = 0, val height: Int = 0,
    val mimeType: String = "", val originalPath: String = "", val addedAt: Long = 0,
    /** 锁着移入时每文件密钥的公钥包裹（Base64）；空表示直接用保险箱钥匙加密。 */
    val wrappedFileKey: String = "",
    /** 观看进度只存在加密清单里，不进普通播放记录，避免明文落盘标题。 */
    val progressPositionMs: Long = 0,
    val progressDurationMs: Long = 0,
    val progressUpdatedAt: Long = 0,
    /** 加密文件在哪："public" = 下载/随播；"" 或 "private" = 旧版私有目录（待迁移）。 */
    val storage: String = "",
    /** 加密文件被外部删了（运行时查出来的，不存清单，文件回来会自动恢复）。 */
    val missing: Boolean = false,
)

data class VaultImportItem(
    val uriString: String, val name: String, val kind: VaultKind,
    val sizeBytes: Long = 0, val durationMs: Long = 0, val width: Int = 0, val height: Int = 0,
    val mimeType: String = "", val originalPath: String = "",
)

sealed interface VaultImportResult {
    data class Success(val entry: VaultEntry) : VaultImportResult
    data class NeedDeleteConsent(val intentSender: IntentSender, val entryId: String) : VaultImportResult
    data class Failure(val message: String) : VaultImportResult
}

// ---------------------------------------------------------------------------
// 纯加密核心：只用 javax.crypto / java.io，JVM 单元测试可以直接跑。
// ---------------------------------------------------------------------------

object VaultCrypto {
    const val CHUNK_BYTES = 256 * 1024
    const val TAG_BYTES = 16
    const val HEADER_BYTES = 24 // 魔数 4 + 基础 IV 12 + 明文长度 8
    const val PBKDF2_ITERATIONS = 210_000
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'P'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private val random = SecureRandom()

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** 流式算 SHA-256（迁移整份校验用，不把大文件装进内存）。 */
    fun sha256Hex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(256 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** 密码 -> 包钥匙用的钥匙。慢是故意的：猜密码的成本被放大 21 万倍。 */
    fun deriveKek(pin: String, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    /** 用 kek 把保险箱钥匙包起来，返回 (IV, 密文)。 */
    fun wrapKey(kek: ByteArray, vaultKey: ByteArray): Pair<ByteArray, ByteArray> {
        val iv = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(128, iv))
        return iv to cipher.doFinal(vaultKey)
    }

    /** 解包；密码不对会抛异常（GCM 校验不过），不会解出假钥匙。 */
    fun unwrapKey(kek: ByteArray, iv: ByteArray, wrapped: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(wrapped)
    }

    // ---- 非对称包裹：锁着也能移入 ----
    // 公钥明文存配置，锁着时用它包每文件随机密钥；私钥被保险箱钥匙
    // 包着存，解锁后才能解开。锁着只能往里放、看不了。

    fun generateRsaKeyPair(): Pair<ByteArray, ByteArray> {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048, random)
        val pair = generator.generateKeyPair()
        return pair.public.encoded to pair.private.encoded
    }

    private fun oaepSpec() = OAEPParameterSpec(
        "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT,
    )

    fun rsaWrapFileKey(publicKeyBytes: ByteArray, fileKey: ByteArray): ByteArray {
        val publicKey = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(publicKeyBytes))
        val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey, oaepSpec())
        return cipher.doFinal(fileKey)
    }

    fun rsaUnwrapFileKey(privateKeyBytes: ByteArray, wrapped: ByteArray): ByteArray {
        val privateKey = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(privateKeyBytes))
        val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        cipher.init(Cipher.DECRYPT_MODE, privateKey, oaepSpec())
        return cipher.doFinal(wrapped)
    }

    /** 小块数据（元数据）加密：IV 拼在密文前面。 */
    fun encryptBytes(key: ByteArray, plain: ByteArray): ByteArray {
        val iv = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return iv + cipher.doFinal(plain)
    }

    fun decryptBytes(key: ByteArray, data: ByteArray): ByteArray {
        require(data.size > 12 + TAG_BYTES) { "数据太短" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, data.copyOfRange(0, 12)),
        )
        return cipher.doFinal(data.copyOfRange(12, data.size))
    }

    // ---- 分块文件格式 ----
    // 头：魔数(4) + 基础IV(12) + 明文总长(8, 大端)
    // 之后每块：密文 + 16 字节校验标签；除最后一块外每块明文都是 256KB。
    // 第 i 块的 IV = 基础IV 后 8 字节与 i 异或；AAD = 条目 id，
    // 所以块不能被搬到别的条目里、也不能调换顺序蒙混过关。

    fun chunkCount(plainSize: Long): Long =
        if (plainSize <= 0) 0 else (plainSize + CHUNK_BYTES - 1) / CHUNK_BYTES

    fun chunkPlainLength(plainSize: Long, index: Long): Int {
        val remaining = plainSize - index * CHUNK_BYTES
        return remaining.coerceIn(0, CHUNK_BYTES.toLong()).toInt()
    }

    /** 第 index 块在加密文件里的起始位置。 */
    fun frameOffset(index: Long): Long = HEADER_BYTES + index * (CHUNK_BYTES + TAG_BYTES)

    fun encryptedSize(plainSize: Long): Long =
        HEADER_BYTES + plainSize + chunkCount(plainSize) * TAG_BYTES

    fun ivForChunk(baseIv: ByteArray, index: Long): ByteArray {
        val iv = baseIv.copyOf()
        var v = index
        for (i in 11 downTo 4) {
            iv[i] = (iv[i].toInt() xor (v and 0xff).toInt()).toByte()
            v = v shr 8
        }
        return iv
    }

    private fun chunkCipher(mode: Int, key: ByteArray, baseIv: ByteArray, index: Long, aad: ByteArray): Cipher {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ivForChunk(baseIv, index)))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher
    }

    fun decryptChunk(
        frame: ByteArray, key: ByteArray, baseIv: ByteArray, index: Long, aad: ByteArray,
    ): ByteArray = chunkCipher(Cipher.DECRYPT_MODE, key, baseIv, index, aad).doFinal(frame)

    /**
     * 流式加密：边读边写，不把大文件装进内存。
     * 返回明文的 SHA-256（十六进制），调用方拿它做完整性校验。
     * plainSize 必须事先知道（写在文件头里）；实际读到的字节数对不上就抛错。
     */
    fun encryptStream(
        input: InputStream, output: OutputStream, key: ByteArray, aad: ByteArray, plainSize: Long,
    ): String {
        val baseIv = randomBytes(12)
        output.write(MAGIC)
        output.write(baseIv)
        val sizeBytes = ByteArray(8)
        var v = plainSize
        for (i in 7 downTo 0) {
            sizeBytes[i] = (v and 0xff).toByte()
            v = v shr 8
        }
        output.write(sizeBytes)
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(CHUNK_BYTES)
        var index = 0L
        var total = 0L
        while (true) {
            var filled = 0
            while (filled < CHUNK_BYTES) {
                val read = input.read(buffer, filled, CHUNK_BYTES - filled)
                if (read < 0) break
                filled += read
            }
            if (filled == 0) break
            digest.update(buffer, 0, filled)
            val cipher = chunkCipher(Cipher.ENCRYPT_MODE, key, baseIv, index, aad)
            output.write(cipher.doFinal(buffer, 0, filled))
            total += filled
            index++
            if (filled < CHUNK_BYTES) break
        }
        if (total != plainSize) {
            throw IOException("文件大小对不上（声明 $plainSize，实际 $total）")
        }
        output.flush()
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** 读文件头，返回 (基础IV, 明文总长)；不是本格式就抛错。 */
    fun parseHeader(header: ByteArray): Pair<ByteArray, Long> {
        require(header.size >= HEADER_BYTES) { "文件头太短" }
        require(header.copyOfRange(0, 4).contentEquals(MAGIC)) { "不是隐私空间文件" }
        var size = 0L
        for (i in 16 until 24) size = (size shl 8) or (header[i].toInt() and 0xff).toLong()
        return header.copyOfRange(4, 16) to size
    }

    /**
     * 流式解密到 output（可为 null，只校验不写出）。
     * 返回明文 SHA-256。任何一块被改过都会抛错（GCM 校验）。
     */
    fun decryptStream(
        input: InputStream, output: OutputStream?, key: ByteArray, aad: ByteArray,
    ): String {
        val header = ByteArray(HEADER_BYTES)
        var got = 0
        while (got < HEADER_BYTES) {
            val read = input.read(header, got, HEADER_BYTES - got)
            if (read < 0) throw IOException("加密文件不完整（缺文件头）")
            got += read
        }
        val (baseIv, plainSize) = parseHeader(header)
        val digest = MessageDigest.getInstance("SHA-256")
        val chunks = chunkCount(plainSize)
        for (index in 0 until chunks) {
            val frameLen = chunkPlainLength(plainSize, index) + TAG_BYTES
            val frame = ByteArray(frameLen)
            var filled = 0
            while (filled < frameLen) {
                val read = input.read(frame, filled, frameLen - filled)
                if (read < 0) throw IOException("加密文件不完整（第 ${index + 1} 块缺失）")
                filled += read
            }
            val plain = decryptChunk(frame, key, baseIv, index, aad)
            digest.update(plain)
            output?.write(plain)
        }
        output?.flush()
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // ---- 元数据 JSON（纯 Kotlin，不依赖 org.json，方便单元测试） ----

    fun entriesToJson(
        entries: List<VaultEntry>,
        shaById: Map<String, String>,
        generation: Long = 0,
    ): String {
        val list = entries.map { e ->
            linkedMapOf<String, Any?>(
                "id" to e.id, "name" to e.name, "kind" to e.kind.name,
                "sizeBytes" to e.sizeBytes, "durationMs" to e.durationMs,
                "width" to e.width, "height" to e.height,
                "mimeType" to e.mimeType, "originalPath" to e.originalPath,
                "addedAt" to e.addedAt, "sha" to (shaById[e.id] ?: ""),
                "wrappedFileKey" to e.wrappedFileKey,
                "progressPositionMs" to e.progressPositionMs,
                "progressDurationMs" to e.progressDurationMs,
                "progressUpdatedAt" to e.progressUpdatedAt,
                "storage" to e.storage,
            )
        }
        return JsonMini.write(
            linkedMapOf<String, Any?>(
                "version" to 2, "generation" to generation, "entries" to list,
            ),
        )
    }

    /** 清单的代次号：私有清单和公共清单包比新旧用（越大越新）。 */
    fun metaGenerationFromJson(json: String): Long = runCatching {
        val root = JsonMini.parse(json) as? Map<*, *> ?: return 0
        (root["generation"] as? Number)?.toLong() ?: 0
    }.getOrDefault(0)

    fun entriesFromJson(json: String): Pair<List<VaultEntry>, Map<String, String>> {
        val root = JsonMini.parse(json) as? Map<*, *> ?: return emptyList<VaultEntry>() to emptyMap()
        val raw = root["entries"] as? List<*> ?: return emptyList<VaultEntry>() to emptyMap()
        val entries = mutableListOf<VaultEntry>()
        val sha = mutableMapOf<String, String>()
        for (item in raw) {
            val m = item as? Map<*, *> ?: continue
            val id = m["id"] as? String ?: continue
            if (id.isBlank()) continue
            entries += VaultEntry(
                id = id,
                name = m["name"] as? String ?: "",
                kind = runCatching { VaultKind.valueOf(m["kind"] as? String ?: "FILE") }
                    .getOrDefault(VaultKind.FILE),
                sizeBytes = (m["sizeBytes"] as? Number)?.toLong() ?: 0,
                durationMs = (m["durationMs"] as? Number)?.toLong() ?: 0,
                width = (m["width"] as? Number)?.toInt() ?: 0,
                height = (m["height"] as? Number)?.toInt() ?: 0,
                mimeType = m["mimeType"] as? String ?: "",
                originalPath = m["originalPath"] as? String ?: "",
                addedAt = (m["addedAt"] as? Number)?.toLong() ?: 0,
                wrappedFileKey = m["wrappedFileKey"] as? String ?: "",
                progressPositionMs = (m["progressPositionMs"] as? Number)?.toLong() ?: 0,
                progressDurationMs = (m["progressDurationMs"] as? Number)?.toLong() ?: 0,
                progressUpdatedAt = (m["progressUpdatedAt"] as? Number)?.toLong() ?: 0,
                storage = m["storage"] as? String ?: "",
            )
            (m["sha"] as? String)?.takeIf { it.isNotBlank() }?.let { sha[id] = it }
        }
        return entries to sha
    }
}

/** 极简 JSON 读写（对象/数组/字符串/数字/布尔/null），够保险箱自己的文件用。 */
internal object JsonMini {
    fun write(value: Any?): String {
        val sb = StringBuilder()
        writeInto(sb, value)
        return sb.toString()
    }

    private fun writeInto(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is String -> writeString(sb, value)
            is Boolean -> sb.append(value.toString())
            is Number -> sb.append(value.toString())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, k.toString())
                    sb.append(':')
                    writeInto(sb, v)
                }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                value.forEachIndexed { i, v ->
                    if (i > 0) sb.append(',')
                    writeInto(sb, v)
                }
                sb.append(']')
            }
            else -> writeString(sb, value.toString())
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }

    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value()
        p.ws()
        return v
    }

    private class Parser(private val s: String) {
        private var i = 0
        fun ws() { while (i < s.length && s[i] in " \t\n\r") i++ }
        fun value(): Any? {
            ws()
            if (i >= s.length) return null
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> num()
            }
        }
        private fun expect(word: String) {
            require(s.startsWith(word, i)) { "JSON 格式不对" }
            i += word.length
        }
        private fun obj(): Map<String, Any?> {
            i++ // {
            val map = LinkedHashMap<String, Any?>()
            ws()
            if (i < s.length && s[i] == '}') { i++; return map }
            while (true) {
                ws()
                val key = str()
                ws()
                require(i < s.length && s[i] == ':') { "JSON 格式不对" }
                i++
                map[key] = value()
                ws()
                if (i < s.length && s[i] == ',') { i++; continue }
                if (i < s.length && s[i] == '}') { i++; return map }
                throw IllegalArgumentException("JSON 格式不对")
            }
        }
        private fun arr(): List<Any?> {
            i++ // [
            val list = mutableListOf<Any?>()
            ws()
            if (i < s.length && s[i] == ']') { i++; return list }
            while (true) {
                list += value()
                ws()
                if (i < s.length && s[i] == ',') { i++; continue }
                if (i < s.length && s[i] == ']') { i++; return list }
                throw IllegalArgumentException("JSON 格式不对")
            }
        }
        private fun str(): String {
            require(i < s.length && s[i] == '"') { "JSON 格式不对" }
            i++
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) break
                        when (val e = s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = s.substring(i, (i + 4).coerceAtMost(s.length))
                                sb.append(hex.toInt(16).toChar())
                                i += 4
                            }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("JSON 字符串没结束")
        }
        private fun num(): Number {
            val start = i
            while (i < s.length && s[i] in "-+0123456789.eE") i++
            val text = s.substring(start, i)
            return text.toLongOrNull() ?: text.toDoubleOrNull()
                ?: throw IllegalArgumentException("JSON 数字不对：$text")
        }
    }
}

// ---------------------------------------------------------------------------
// 中断恢复：journal 记录 + 纯逻辑的恢复计划（可单元测试）
// ---------------------------------------------------------------------------

internal data class VaultJournalEntry(
    val op: String,           // import / pending / migrate / purge
    val entryId: String,
    val tempName: String = "",
    // encrypting / pending-delete / pending-import / copying / verified /
    // private-delete / pending-purge
    val phase: String = "",
    val originalUri: String = "",
    val name: String = "",    // 只有下载待存入才记（存入时要用）
    val kind: String = "",
    val mimeType: String = "",
    val sizeBytes: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    /** 迁移时私有原件的整份哈希，校验公共副本用。 */
    val sha: String = "",
)

internal enum class VaultRecoveryActionType {
    DELETE_TEMP, REBUILD_ORPHAN, KEEP_PENDING_DELETE, KEEP_PENDING_IMPORT, DROP_JOURNAL,
}

internal data class VaultRecoveryAction(
    val type: VaultRecoveryActionType,
    val entryId: String,
    val tempName: String = "",
)

/**
 * 根据 journal + 现场文件算出恢复动作。原则：原文件还在时，半成品一律删掉；
 * 已经完整存入（meta 里有）但原文件还没删的，保留记录等删原文件；
 * 下载待存入的文件还在就保留，等解锁后自动存入。
 */
internal fun planVaultRecovery(
    journal: List<VaultJournalEntry>,
    metaIds: Set<String>,
    blobIds: Set<String>,
    tempNames: Set<String>,
    pendingNames: Set<String>,
    // 已从清单删掉、正等着删加密文件的条目：绝不能当孤儿找回复活
    purgeIds: Set<String> = emptySet(),
): List<VaultRecoveryAction> {
    val actions = mutableListOf<VaultRecoveryAction>()
    val referencedBlobs = mutableSetOf<String>()
    val referencedTemps = mutableSetOf<String>()
    for (entry in journal) {
        when {
            // 迁移/清理加密文件的记录由迁移流程自己续跑，这里不处理也不清掉
            entry.op == "migrate" || entry.op == "purge" -> Unit
            entry.op == "pending" || entry.phase == "pending-import" -> {
                if (entry.tempName in pendingNames) {
                    actions += VaultRecoveryAction(
                        VaultRecoveryActionType.KEEP_PENDING_IMPORT, entry.entryId, entry.tempName,
                    )
                } else {
                    actions += VaultRecoveryAction(
                        VaultRecoveryActionType.DROP_JOURNAL, entry.entryId, entry.tempName,
                    )
                }
            }
            entry.phase == "pending-delete" -> {
                if (entry.entryId in metaIds) {
                    referencedBlobs += entry.entryId
                    actions += VaultRecoveryAction(
                        VaultRecoveryActionType.KEEP_PENDING_DELETE, entry.entryId, entry.tempName,
                    )
                } else {
                    // 清单里没有但加密文件在：可能是清单没写成，绝不能删，
                    // 重建一条记录找回（原文件可能已经被删了，这是唯一一份）
                    if (entry.entryId in blobIds && entry.entryId !in purgeIds) {
                        actions += VaultRecoveryAction(
                            VaultRecoveryActionType.REBUILD_ORPHAN, entry.entryId,
                        )
                    }
                    actions += VaultRecoveryAction(
                        VaultRecoveryActionType.DROP_JOURNAL, entry.entryId, entry.tempName,
                    )
                }
            }
            else -> { // encrypting 等中间阶段：原文件还没动，半成品删掉
                if (entry.tempName.isNotBlank()) {
                    referencedTemps += entry.tempName
                    if (entry.tempName in tempNames) {
                        actions += VaultRecoveryAction(
                            VaultRecoveryActionType.DELETE_TEMP, entry.entryId, entry.tempName,
                        )
                    }
                }
                if (entry.entryId in blobIds && entry.entryId !in metaIds &&
                    entry.entryId !in purgeIds
                ) {
                    // 加密文件只在完整校验后才发布，存在即完整；
                    // 清单可能没写成，重建记录而不是删掉
                    actions += VaultRecoveryAction(
                        VaultRecoveryActionType.REBUILD_ORPHAN, entry.entryId,
                    )
                }
                actions += VaultRecoveryAction(
                    VaultRecoveryActionType.DROP_JOURNAL, entry.entryId, entry.tempName,
                )
            }
        }
    }
    // 没人认领的孤儿加密文件（meta 里没有、journal 也没提）：重建记录找回，
    // 绝不能删——清单丢失/写坏时这可能是唯一一份。临时文件才删。
    for (blobId in blobIds) {
        if (blobId !in metaIds && blobId !in referencedBlobs &&
            blobId !in purgeIds &&
            journal.none { it.entryId == blobId && it.op != "migrate" }
        ) {
            actions += VaultRecoveryAction(VaultRecoveryActionType.REBUILD_ORPHAN, blobId)
        }
    }
    for (temp in tempNames) {
        if (temp !in referencedTemps && journal.none { it.tempName == temp }) {
            actions += VaultRecoveryAction(VaultRecoveryActionType.DELETE_TEMP, "", temp)
        }
    }
    return actions
}

// ---------------------------------------------------------------------------
// Vault 单例：状态、设置/解锁、指纹、存入/移出/删除、播放数据源
// ---------------------------------------------------------------------------

object Vault {
    private val _unlocked = mutableStateOf(false)
    val unlocked: State<Boolean> = _unlocked

    /** 条目变化计数，界面读它来刷新列表（entries() 本身不是状态）。 */
    internal val entriesVersion = mutableIntStateOf(0)

    /** 指纹开启流程结束（成功/失败/取消）时回调，界面用来恢复外部界面标记。 */
    internal var enrollDoneCallback: ((Boolean) -> Unit)? = null

    private val mutex = Mutex()
    private val metaLock = Any()

    /** 当前正在显示的隐私空间指纹框；离开页面/上锁时立刻取消，绝不留到别的页面。 */
    @Volatile private var activeBiometricPrompt: BiometricPrompt? = null
    private val lastProgressPersistAt = mutableMapOf<String, Long>()

    internal fun registerBiometricPrompt(prompt: BiometricPrompt) {
        activeBiometricPrompt = prompt
    }

    internal fun unregisterBiometricPrompt(prompt: BiometricPrompt) {
        if (activeBiometricPrompt === prompt) activeBiometricPrompt = null
    }

    internal fun cancelBiometricPrompt() {
        val prompt = activeBiometricPrompt ?: return
        activeBiometricPrompt = null
        runCatching { prompt.cancelAuthentication() }
    }

    /** 待存入处理防重入：解锁触发和进隐私空间页触发可能撞上，只跑一份。 */
    private val pendingImportMutex = Mutex()

    /** 旧版私有文件往下载/随播搬的进度，界面读它显示横幅。 */
    internal data class MigrationUiState(
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val error: String = "",
    )

    internal val migrationState = mutableStateOf(MigrationUiState())
    private val migrationMutex = Mutex()
    @Volatile private var vaultKey: ByteArray? = null
    @Volatile private var entriesCache: List<VaultEntry> = emptyList()
    @Volatile private var shaCache: Map<String, String> = emptyMap()

    /** 加密清单代次号：私有清单和公共清单包比新旧、决定要不要同步。 */
    @Volatile private var metaGeneration: Long = 0

    /** 公共清单包没同步上（冲突/写失败）时的说明，界面横幅提示。 */
    internal val publicBundleError = mutableStateOf("")
    @Volatile private var appContext: Context? = null
    // 正在播放的解密数据源数量：锁定时如果还在播，先把界面锁上，
    // 钥匙等播放结束（数据源关闭）再真正销毁，免得播到一半断掉。
    @Volatile private var openDataSources = 0
    @Volatile private var pendingKeyWipe = false
    // 正在播放隐私空间视频的会话数。点播放离开隐私空间页会触发 lock()，
    // 会话期间钥匙绝不能销毁：ExoPlayer 探测/拖进度/切解码会反复关开数据源，
    // 一关就销毁钥匙，后面再也打不开（v1.3.1 空间内播不了的根因）。
    @Volatile private var playbackSessions = 0
    // 封面只放内存，上锁就清，明文封面不落盘
    private val coverCache = object :
        android.util.LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private const val BIO_ALIAS = "suibo_vault_bio"
    private const val MIN_PIN = 4
    private const val MAX_PIN = 12

    // ---- 路径 ----

    private fun vaultDir(context: Context): File =
        File(context.applicationContext.filesDir, "vault").apply { mkdirs() }
    private fun blobsDir(context: Context): File = File(vaultDir(context), "blobs").apply { mkdirs() }
    private fun tmpDir(context: Context): File = File(vaultDir(context), "tmp").apply { mkdirs() }
    private fun plainTmpDir(context: Context): File =
        File(vaultDir(context), "tmp-plain").apply { mkdirs() }
    private fun pendingDir(context: Context): File =
        File(vaultDir(context), "pending").apply { mkdirs() }
    private fun thumbsDir(context: Context): File =
        File(vaultDir(context), "thumbs").apply { mkdirs() }
    /** 旧版锁着移入的条目记录（私有目录，解锁合并后删；新版记录在公共文件夹）。 */
    private fun lockedEntriesDir(context: Context): File =
        File(vaultDir(context), "locked-entries").apply { mkdirs() }
    private fun configFile(context: Context) = File(vaultDir(context), "vault.json")
    private fun metaFile(context: Context) = File(vaultDir(context), "meta.enc")
    private fun journalFile(context: Context) = File(vaultDir(context), "journal.json")

    /** 认领试错计数（私有目录，防在认领页无限试密码）。 */
    private fun claimStateFile(context: Context) = File(vaultDir(context), "claim-state.json")

    /** 旧版私有加密文件（迁移完就删；新文件一律进下载/随播）。 */
    private fun blobFile(context: Context, id: String) = File(blobsDir(context), "$id.enc")

    private fun remember(context: Context): Context {
        val app = context.applicationContext
        appContext = app
        return app
    }

    // ---- 配置（vault.json：盐、包好的钥匙、试错计数；没有明文密码） ----

    private class Config(
        var salt: ByteArray,
        var pinWrapIv: ByteArray,
        var pinWrappedKey: ByteArray,
        var bioWrapIv: ByteArray? = null,
        var bioWrappedKey: ByteArray? = null,
        // 锁着移入用：公钥明文存；私钥被保险箱钥匙包着存
        var rsaPublicKey: ByteArray? = null,
        var rsaPrivateWrapIv: ByteArray? = null,
        var rsaPrivateWrapped: ByteArray? = null,
        var failCount: Int = 0,
        var lockoutUntil: Long = 0,
        // 保险箱身份编号（改密码不变）：判断公共清单包是不是自家的
        var vaultId: String = "",
    )

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun unb64(text: String?): ByteArray? =
        text?.takeIf { it.isNotBlank() }?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }

    private fun readConfig(context: Context): Config? {
        val file = configFile(context)
        if (!file.exists()) return null
        return runCatching {
            val root = JsonMini.parse(file.readText()) as? Map<*, *> ?: return null
            val salt = unb64(root["salt"] as? String) ?: return null
            val iv = unb64(root["pinWrapIv"] as? String) ?: return null
            val wrapped = unb64(root["pinWrappedKey"] as? String) ?: return null
            Config(
                salt = salt, pinWrapIv = iv, pinWrappedKey = wrapped,
                bioWrapIv = unb64(root["bioWrapIv"] as? String),
                bioWrappedKey = unb64(root["bioWrappedKey"] as? String),
                rsaPublicKey = unb64(root["rsaPublicKey"] as? String),
                rsaPrivateWrapIv = unb64(root["rsaPrivateWrapIv"] as? String),
                rsaPrivateWrapped = unb64(root["rsaPrivateWrapped"] as? String),
                failCount = (root["failCount"] as? Number)?.toInt() ?: 0,
                lockoutUntil = (root["lockoutUntil"] as? Number)?.toLong() ?: 0,
                vaultId = root["vaultId"] as? String ?: "",
            )
        }.getOrNull()
    }

    private fun writeConfig(context: Context, config: Config) {
        val json = JsonMini.write(
            linkedMapOf<String, Any?>(
                "version" to 1,
                "salt" to b64(config.salt),
                "pinWrapIv" to b64(config.pinWrapIv),
                "pinWrappedKey" to b64(config.pinWrappedKey),
                "bioWrapIv" to config.bioWrapIv?.let { b64(it) },
                "bioWrappedKey" to config.bioWrappedKey?.let { b64(it) },
                "rsaPublicKey" to config.rsaPublicKey?.let { b64(it) },
                "rsaPrivateWrapIv" to config.rsaPrivateWrapIv?.let { b64(it) },
                "rsaPrivateWrapped" to config.rsaPrivateWrapped?.let { b64(it) },
                "failCount" to config.failCount,
                "lockoutUntil" to config.lockoutUntil,
                "vaultId" to config.vaultId,
            ),
        )
        atomicWrite(configFile(context), json.toByteArray(Charsets.UTF_8))
    }

    /** 先写临时文件、刷盘、再改名，中途被杀也不会写坏。 */
    private fun atomicWrite(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
            runCatching { out.fd.sync() }
        }
        if (!tmp.renameTo(target)) {
            FileOutputStream(target).use { it.write(bytes) }
            tmp.delete()
        }
    }

    // ---- journal（明文操作记录，字段尽量少） ----

    @Synchronized
    private fun readJournal(context: Context): MutableList<VaultJournalEntry> {
        val file = journalFile(context)
        if (!file.exists()) return mutableListOf()
        return runCatching {
            val root = JsonMini.parse(file.readText()) as? Map<*, *> ?: return mutableListOf()
            val raw = root["entries"] as? List<*> ?: return mutableListOf()
            raw.mapNotNull { item ->
                val m = item as? Map<*, *> ?: return@mapNotNull null
                VaultJournalEntry(
                    op = m["op"] as? String ?: "",
                    entryId = m["entryId"] as? String ?: "",
                    tempName = m["tempName"] as? String ?: "",
                    phase = m["phase"] as? String ?: "",
                    originalUri = m["originalUri"] as? String ?: "",
                    name = m["name"] as? String ?: "",
                    kind = m["kind"] as? String ?: "",
                    mimeType = m["mimeType"] as? String ?: "",
                    sizeBytes = (m["sizeBytes"] as? Number)?.toLong() ?: 0,
                    width = (m["width"] as? Number)?.toInt() ?: 0,
                    height = (m["height"] as? Number)?.toInt() ?: 0,
                    sha = m["sha"] as? String ?: "",
                )
            }.toMutableList()
        }.getOrDefault(mutableListOf())
    }

    @Synchronized
    private fun writeJournal(context: Context, entries: List<VaultJournalEntry>) {
        val json = JsonMini.write(
            linkedMapOf<String, Any?>(
                "version" to 1,
                "entries" to entries.map { e ->
                    linkedMapOf<String, Any?>(
                        "op" to e.op, "entryId" to e.entryId, "tempName" to e.tempName,
                        "phase" to e.phase, "originalUri" to e.originalUri,
                        "name" to e.name, "kind" to e.kind, "mimeType" to e.mimeType,
                        "sizeBytes" to e.sizeBytes, "width" to e.width, "height" to e.height,
                        "sha" to e.sha,
                    )
                },
            ),
        )
        atomicWrite(journalFile(context), json.toByteArray(Charsets.UTF_8))
    }

    @Synchronized
    private fun journalUpsert(context: Context, entry: VaultJournalEntry) {
        val list = readJournal(context)
        list.removeAll { it.entryId == entry.entryId && it.op == entry.op }
        list += entry
        writeJournal(context, list)
    }

    @Synchronized
    private fun journalRemove(context: Context, entryId: String, op: String? = null) {
        val list = readJournal(context)
        val before = list.size
        list.removeAll { it.entryId == entryId && (op == null || it.op == op) }
        if (list.size != before) writeJournal(context, list)
    }

    // ---- 公共清单包（下载/随播/vault-meta.suiboenc） ----

    private fun configFingerprint(config: Config): String =
        VaultBundleCodec.configFingerprint(config.salt, config.pinWrappedKey)

    /** 读公共清单包（主+备份都读，代次大的排前面）；读不到/坏了的跳过。 */
    private fun readPublicBundles(context: Context): List<VaultBundle> {
        val bundles = mutableListOf<VaultBundle>()
        for (name in listOf(VaultPublicNames.META_NAME, VaultPublicNames.META_BAK_NAME)) {
            val bytes = VaultPublicStore.readBytes(context, name) ?: continue
            VaultBundleCodec.decode(bytes)?.let { bundles += it }
        }
        return bundles.sortedByDescending { it.generation }
    }

    /**
     * 公共文件夹里是不是有一份别人的隐私空间数据（清单包和本机配置对不上）。
     * 有的话绝不能覆盖它，存入/迁移都要停下来让用户先处理。
     */
    private fun publicBundleConflict(context: Context): Boolean {
        val config = readConfig(context) ?: return false
        val primary = VaultPublicStore.readBytes(context, VaultPublicNames.META_NAME)
            ?.let { VaultBundleCodec.decode(it) } ?: return false
        return !VaultBundleCodec.matchesConfig(
            primary, config.vaultId, configFingerprint(config),
        )
    }

    private fun ensureVaultId(context: Context, config: Config): Config {
        if (config.vaultId.isBlank()) {
            config.vaultId = UUID.randomUUID().toString()
            writeConfig(context, config)
        }
        return config
    }

    /**
     * 把加密清单 + 恢复材料同步到公共文件夹。顺序：先把现有主包轮换成
     * 备份包，再写新主包——中途被杀至少有一份完好的。
     * 同步失败不抛错（私有清单已经落盘，文件不会丢），记下原因给界面
     * 提示，下次解锁/重试时再同步；但绝不覆盖别人的清单包。
     */
    private fun syncPublicBundle(
        context: Context,
        key: ByteArray,
        entries: List<VaultEntry> = entriesCache,
        sha: Map<String, String> = shaCache,
        generation: Long = metaGeneration,
    ): Boolean {
        return runCatching {
            val config = ensureVaultId(context, readConfig(context) ?: return false)
            val fingerprint = configFingerprint(config)
            val primaryBytes = VaultPublicStore.readBytes(context, VaultPublicNames.META_NAME)
            val primary = primaryBytes?.let { VaultBundleCodec.decode(it) }
            if (primary != null &&
                !VaultBundleCodec.matchesConfig(primary, config.vaultId, fingerprint)
            ) {
                publicBundleError.value =
                    "下载/随播 里有一份别的隐私空间数据，没有覆盖它。" +
                        "先处理掉那份数据，再点重试搬运"
                return false
            }
            val json = VaultCrypto.entriesToJson(entries, sha, generation)
            val bundle = VaultBundle(
                generation = generation,
                vaultId = config.vaultId,
                configFingerprint = fingerprint,
                salt = config.salt,
                pinWrapIv = config.pinWrapIv,
                pinWrappedKey = config.pinWrappedKey,
                rsaPublicKey = config.rsaPublicKey,
                rsaPrivateWrapIv = config.rsaPrivateWrapIv,
                rsaPrivateWrapped = config.rsaPrivateWrapped,
                metaEncrypted = VaultCrypto.encryptBytes(
                    key, json.toByteArray(Charsets.UTF_8),
                ),
            )
            // 轮换备份：现有主包完好且是自家的，才拿它当备份；
            // 主包已坏就保留旧备份，别把完好的备份冲掉
            if (primary != null && primaryBytes != null) {
                val bak = VaultPublicStore.readBytes(context, VaultPublicNames.META_BAK_NAME)
                    ?.let { VaultBundleCodec.decode(it) }
                if (bak == null ||
                    VaultBundleCodec.matchesConfig(bak, config.vaultId, fingerprint)
                ) {
                    VaultPublicStore.writeBytes(
                        context, VaultPublicNames.META_BAK_NAME, primaryBytes,
                    )
                }
            }
            val ok = VaultPublicStore.writeBytes(
                context, VaultPublicNames.META_NAME, VaultBundleCodec.encode(bundle),
            )
            if (ok) {
                publicBundleError.value = ""
            } else {
                publicBundleError.value =
                    "清单没能同步到下载/随播（旧安卓可能需要存储权限），" +
                        "文件还在隐私空间里，下次解锁会自动重试"
            }
            ok
        }.getOrElse {
            publicBundleError.value =
                "清单没能同步到下载/随播，文件还在隐私空间里，下次解锁会自动重试"
            false
        }
    }

    /**
     * 只更新公共清单包里的配置材料（改密码后锁着同步用），
     * 加密清单原文原样保留。没有现有清单包就不写，免得造出空清单。
     */
    private fun syncPublicBundlePreservingMeta(
        context: Context,
        key: ByteArray,
        oldFingerprint: String,
    ): Boolean {
        val config = ensureVaultId(context, readConfig(context) ?: return false)
        val fingerprint = configFingerprint(config)
        // 改密码后指纹变了，用改之前的指纹认自家的清单包
        val existing = readPublicBundles(context).firstOrNull {
            VaultBundleCodec.matchesConfig(it, config.vaultId, oldFingerprint)
        } ?: return false
        val bundle = VaultBundle(
            generation = existing.generation + 1,
            vaultId = config.vaultId,
            configFingerprint = fingerprint,
            salt = config.salt,
            pinWrapIv = config.pinWrapIv,
            pinWrappedKey = config.pinWrappedKey,
            rsaPublicKey = config.rsaPublicKey,
            rsaPrivateWrapIv = config.rsaPrivateWrapIv,
            rsaPrivateWrapped = config.rsaPrivateWrapped,
            metaEncrypted = existing.metaEncrypted,
        )
        val ok = VaultPublicStore.writeBytes(
            context, VaultPublicNames.META_NAME, VaultBundleCodec.encode(bundle),
        )
        if (!ok) {
            publicBundleError.value =
                "新密码没能同步到下载/随播，下次解锁会自动重试"
        }
        return ok
    }

    /**
     * 公共清单包比私有清单新（比如私有数据被清过一半、或清单包是
     * 另一台设备同步过来的同一保险箱）时，以公共清单包为准认领过来。
     * 身份对不上或解不开就不动，私有清单照常可用。
     */
    private fun adoptPublicBundleIfNewer(context: Context, key: ByteArray) {
        runCatching {
            val config = readConfig(context) ?: return
            val fingerprint = configFingerprint(config)
            val bundle = readPublicBundles(context).firstOrNull {
                VaultBundleCodec.matchesConfig(it, config.vaultId, fingerprint)
            } ?: return
            if (bundle.generation <= metaGeneration) return
            val plain = VaultCrypto.decryptBytes(key, bundle.metaEncrypted)
            val json = String(plain, Charsets.UTF_8)
            val parsed = VaultCrypto.entriesFromJson(json)
            entriesCache = parsed.first.sortedByDescending { it.addedAt }
            shaCache = parsed.second
            metaGeneration = maxOf(
                bundle.generation, VaultCrypto.metaGenerationFromJson(json),
            )
            // 清单包里的密码包裹可能更新（改过密码），一并认领，
            // 指纹包裹和试错计数是本机的，保留不动
            if (configFingerprint(config) != bundle.configFingerprint) {
                config.salt = bundle.salt
                config.pinWrapIv = bundle.pinWrapIv
                config.pinWrappedKey = bundle.pinWrappedKey
                config.rsaPublicKey = bundle.rsaPublicKey ?: config.rsaPublicKey
                config.rsaPrivateWrapIv = bundle.rsaPrivateWrapIv ?: config.rsaPrivateWrapIv
                config.rsaPrivateWrapped = bundle.rsaPrivateWrapped ?: config.rsaPrivateWrapped
                if (bundle.vaultId.isNotBlank()) config.vaultId = bundle.vaultId
                writeConfig(context, config)
            }
            writePrivateMeta(context, key, bumpGeneration = false)
            entriesVersion.intValue++
        }
    }

    // ---- 加密文件位置（公共优先，私有旧副本兜底） ----

    private fun publicBlobExists(context: Context, entryId: String): Boolean =
        VaultPublicStore.exists(context, VaultPublicNames.blobName(entryId))

    private fun blobExistsAnywhere(context: Context, entryId: String): Boolean =
        publicBlobExists(context, entryId) || blobFile(context, entryId).exists()

    /**
     * 打开条目的加密文件读流：清单说在公共文件夹就读公共的，
     * 公共的被外部删了但私有旧副本还在就读私有的（迁移没清完时）；
     * 清单还没提交迁移时读私有原件，公共半成品不冒充。
     */
    private fun openBlobInput(context: Context, entry: VaultEntry): InputStream? {
        val publicName = VaultPublicNames.blobName(entry.id)
        val private = blobFile(context, entry.id)
        return if (entry.storage == "public") {
            VaultPublicStore.openInputByName(context, publicName)
                ?: if (private.exists()) FileInputStream(private) else null
        } else {
            if (private.exists()) {
                FileInputStream(private)
            } else {
                VaultPublicStore.openInputByName(context, publicName)
            }
        }
    }

    /** 随机读打开条目的加密文件（播放/取帧用），规则同 [openBlobInput]。 */
    private fun openBlobReader(context: Context, entry: VaultEntry): VaultRandomReader? {
        val publicName = VaultPublicNames.blobName(entry.id)
        val private = blobFile(context, entry.id)
        return if (entry.storage == "public") {
            VaultPublicStore.openRandomReader(context, publicName)
                ?: if (private.exists()) {
                    runCatching { VaultRandomReader.fromFile(private) }.getOrNull()
                } else {
                    null
                }
        } else {
            if (private.exists()) {
                runCatching { VaultRandomReader.fromFile(private) }.getOrNull()
            } else {
                VaultPublicStore.openRandomReader(context, publicName)
            }
        }
    }

    /**
     * 删掉条目的加密文件（公共+私有+锁着记录都删）。
     * 返回 true 表示确实删干净了；删不掉返回 false，调用方记 journal
     * 下次恢复时重试，绝不让它被当孤儿找回复活。
     */
    private fun deleteBlobEverywhere(context: Context, entryId: String): Boolean {
        val publicGone = VaultPublicStore.delete(
            context, VaultPublicNames.blobName(entryId),
        )
        val recordGone = VaultPublicStore.delete(
            context, VaultPublicNames.lockedRecordName(entryId),
        )
        val private = blobFile(context, entryId)
        val privateGone = !private.exists() || private.delete()
        File(lockedEntriesDir(context), "$entryId.json").delete()
        return publicGone && recordGone && privateGone
    }

    /** 加密文件删不掉时记一笔，恢复流程重试删、且不当孤儿找回。 */
    private fun journalPurgeIfNeeded(context: Context, entryId: String, gone: Boolean) {
        if (gone) {
            journalRemove(context, entryId, "purge")
        } else {
            journalUpsert(
                context,
                VaultJournalEntry(
                    op = "purge", entryId = entryId, phase = "pending-purge",
                ),
            )
        }
    }

    /** 刷新每条的文件丢失标记（外部删了下载/随播 里的加密文件时如实显示）。 */
    internal fun refreshEntryAvailability(context: Context) {
        val ctx = remember(context)
        if (entriesCache.isEmpty()) return
        synchronized(metaLock) {
            refreshEntryAvailabilityLocked(ctx)
        }
    }

    private fun refreshEntryAvailabilityLocked(ctx: Context) {
        val publicIds = VaultPublicStore.list(ctx)
            .filter { !it.pending }
            .mapNotNull { VaultPublicNames.blobEntryId(it.name) }
            .toSet()
        var changed = false
        val next = entriesCache.map { entry ->
            val missing = vaultEntryMissing(
                publicExists = entry.id in publicIds,
                privateExists = blobFile(ctx, entry.id).exists(),
            )
            if (missing != entry.missing) {
                changed = true
                entry.copy(missing = missing)
            } else {
                entry
            }
        }
        if (changed) {
            entriesCache = next
            entriesVersion.intValue++
        }
    }

    /**
     * 确保有非对称钥匙对（锁着移入用）。首次设置和每次解锁时调用：
     * 老保险箱没有就现在生成补上，之后锁着也能移入。
     * 私钥被保险箱钥匙包着存配置，改密码/指纹重绑都不影响它。
     */
    private fun ensureRsaKeyPair(context: Context, key: ByteArray) {
        runCatching {
            val config = readConfig(context) ?: return
            if (config.rsaPublicKey != null && config.rsaPrivateWrapped != null &&
                config.rsaPrivateWrapIv != null
            ) return
            val (publicBytes, privateBytes) = VaultCrypto.generateRsaKeyPair()
            val (iv, wrapped) = VaultCrypto.wrapKey(key, privateBytes)
            privateBytes.fill(0)
            config.rsaPublicKey = publicBytes
            config.rsaPrivateWrapIv = iv
            config.rsaPrivateWrapped = wrapped
            writeConfig(context, config)
            // 新生成的公钥要同步进公共清单包，认领后锁着移入的才能恢复
            syncPublicBundle(context, key)
        }
    }

    /** 解锁状态下取出私钥（用完销毁）；没解锁/没钥匙对返回 null。 */
    private fun rsaPrivateKey(context: Context): ByteArray? {
        val key = vaultKey ?: return null
        val config = readConfig(context) ?: return null
        val iv = config.rsaPrivateWrapIv ?: return null
        val wrapped = config.rsaPrivateWrapped ?: return null
        return runCatching { VaultCrypto.unwrapKey(key, iv, wrapped) }.getOrNull()
    }

    /** 某条目的解密钥匙副本（用完销毁）：锁着移入的走私钥解包，其余用保险箱钥匙。 */
    private fun entryKeyCopy(context: Context, entry: VaultEntry): ByteArray? {
        if (entry.wrappedFileKey.isBlank()) return keyCopy()
        val privateBytes = rsaPrivateKey(context) ?: return null
        return try {
            val wrapped = unb64(entry.wrappedFileKey) ?: return null
            runCatching { VaultCrypto.rsaUnwrapFileKey(privateBytes, wrapped) }.getOrNull()
        } finally {
            privateBytes.fill(0)
        }
    }

    /**
     * 解锁后把锁着移入的条目记录合并进加密清单：新版记录在公共文件夹
     * （混合加密，认领后也能合并），旧版私有记录一并处理。
     * 加密文件被外部删了的条目也合并进来如实标丢失，可删记录；
     * 记录解不开就先留着（可能是私钥还没补上），不丢。
     */
    private fun mergeLockedEntries(context: Context) {
        var changed = false
        fun merge(entry: VaultEntry, sha: Map<String, String>) {
            if (entriesCache.none { it.id == entry.id }) {
                val located = if (entry.storage.isBlank()) {
                    entry.copy(storage = "public")
                } else {
                    entry
                }
                entriesCache = listOf(located) + entriesCache
                shaCache = shaCache + sha
                changed = true
            }
        }
        // 公共文件夹里的锁着记录
        val privateBytes = rsaPrivateKey(context)
        if (privateBytes != null) {
            try {
                val records = VaultPublicStore.list(context)
                    .filter { !it.pending && VaultPublicNames.isLockedRecordName(it.name) }
                for (record in records) {
                    val bytes = VaultPublicStore.openInput(context, record)
                        ?.use { it.readBytes() } ?: continue
                    val decoded = VaultLockedRecordCodec.decode(bytes, privateBytes)
                        ?: continue
                    merge(decoded.first, decoded.second)
                    VaultPublicStore.delete(context, record.name)
                }
            } finally {
                privateBytes.fill(0)
            }
        }
        // 旧版私有目录里的锁着记录
        val dir = lockedEntriesDir(context)
        val files = dir.listFiles()?.filter { it.name.endsWith(".json") } ?: emptyList()
        for (file in files) {
            val parsed = runCatching {
                val root = JsonMini.parse(file.readText()) as? Map<*, *> ?: return@runCatching null
                val entryJson = root["entry"] as? String ?: return@runCatching null
                VaultCrypto.entriesFromJson(entryJson)
            }.getOrNull()
            val entry = parsed?.first?.firstOrNull()
            if (entry != null) {
                // 旧记录的加密文件在私有目录，storage 保持原样等迁移搬
                if (entriesCache.none { it.id == entry.id }) {
                    entriesCache = listOf(entry) + entriesCache
                    shaCache = shaCache + parsed.second
                    changed = true
                }
            }
            file.delete()
        }
        if (changed) {
            entriesCache = entriesCache.sortedByDescending { it.addedAt }
            vaultKey?.let { saveMeta(context, it) }
            entriesVersion.intValue++
        }
    }

    // ---- 元数据（加密） ----

    private fun loadMeta(context: Context, key: ByteArray) {
        val file = metaFile(context)
        if (!file.exists() || file.length() == 0L) {
            // 私有清单没了：先空着，recover 会认领公共清单包/把孤儿找回
            entriesCache = emptyList()
            shaCache = emptyMap()
            metaGeneration = 0
            return
        }
        val json = runCatching {
            String(VaultCrypto.decryptBytes(key, file.readBytes()), Charsets.UTF_8)
        }.recoverCatching {
            // 主清单坏了用上一份备份，别让全部条目消失
            val bak = File(vaultDir(context), "meta.enc.bak")
            String(VaultCrypto.decryptBytes(key, bak.readBytes()), Charsets.UTF_8)
        }.getOrElse {
            // 私有清单全坏了也不拦解锁：recover 会认领公共清单包/找回孤儿
            entriesCache = emptyList()
            shaCache = emptyMap()
            metaGeneration = 0
            return
        }
        val parsed = VaultCrypto.entriesFromJson(json)
        entriesCache = parsed.first.sortedByDescending { it.addedAt }
        shaCache = parsed.second
        metaGeneration = VaultCrypto.metaGenerationFromJson(json)
    }

    /** 只写私有清单缓存（不 bump 代次时用于认领公共清单包后落盘）。 */
    private fun writePrivateMeta(context: Context, key: ByteArray, bumpGeneration: Boolean) {
        if (bumpGeneration) metaGeneration++
        val json = VaultCrypto.entriesToJson(entriesCache, shaCache, metaGeneration)
        val target = metaFile(context)
        if (target.exists() && target.length() > 0) {
            runCatching {
                target.copyTo(File(vaultDir(context), "meta.enc.bak"), overwrite = true)
            }
        }
        atomicWrite(target, VaultCrypto.encryptBytes(key, json.toByteArray(Charsets.UTF_8)))
    }

    /**
     * 保存加密清单：先写私有缓存，再同步到公共文件夹的清单包。
     * 播放进度那种高频小更新传 syncPublic=false，只在退出时同步，
     * 免得每 10 秒重写一遍公共文件；代次号照常递增，下次解锁
     * 发现公共清单包落后会自动补同步。
     */
    private fun saveMeta(context: Context, key: ByteArray, syncPublic: Boolean = true) {
        synchronized(metaLock) {
            writePrivateMeta(context, key, bumpGeneration = true)
            entriesVersion.intValue++
            if (syncPublic) syncPublicBundle(context, key)
        }
    }

    // ---- 中断恢复 ----

    /**
     * 解锁后清理上次中断留下的半成品，并重试删掉「已存入但原文件还没删」的原文件
     * （删不掉的保留记录，不硬来）。下载待存入的保留，等 processPendingImports。
     * 旧版私有文件往下载/随播搬是慢活，放后台跑（见 scheduleMigration）。
     */
    private fun recover(context: Context) {
        runCatching {
            val key = vaultKey
            // 公共清单包更新就先认领它，再补非对称钥匙对（老保险箱迁移），
            // 然后合并锁着移入的条目，免得它们被当孤儿找回成「找回的文件」
            if (key != null) adoptPublicBundleIfNewer(context, key)
            if (key != null) ensureRsaKeyPair(context, key)

            val journal = readJournal(context)
            val purgeIds = journal.filter { it.op == "purge" }.map { it.entryId }.toSet()
            // 已删条目的加密文件重试删掉；删干净了就清记录
            for (entryId in purgeIds) {
                if (entriesCache.none { it.id == entryId }) {
                    journalPurgeIfNeeded(context, entryId, deleteBlobEverywhere(context, entryId))
                } else {
                    journalRemove(context, entryId, "purge")
                }
            }
            val publicFiles = VaultPublicStore.list(context)
            // 没人认领的未发布半成品（存入/迁移写到一半被杀）：删掉，
            // 完好副本在私有目录或原文件还在，不丢。迁移中的由迁移流程
            // 自己按状态机处理，这里跳过它记着的条目。
            val migrateIds = journal.filter { it.op == "migrate" }.map { it.entryId }.toSet()
            for (file in publicFiles) {
                if (!file.pending) continue
                val blobId = VaultPublicNames.blobEntryId(file.name)
                if (blobId != null && blobId in migrateIds) continue
                when {
                    VaultPublicNames.isMetaName(file.name) -> {
                        // 清单包写到一半：发布它之前先确认能解析，不能就删
                        val bytes = VaultPublicStore.openInput(context, file)
                            ?.use { it.readBytes() }
                        if (bytes != null && VaultBundleCodec.decode(bytes) != null) {
                            VaultPublicStore.publish(context, file)
                        } else {
                            VaultPublicStore.deleteOne(context, file)
                        }
                    }
                    VaultPublicNames.isLockedRecordName(file.name) -> {
                        // 锁着记录写完没来得及发布：先发布，合并时解不开会留着，
                        // 绝不直接删（删了锁着移入的文件就找不回来了）
                        VaultPublicStore.publish(context, file)
                    }
                    blobId == null || entriesCache.none { it.id == blobId } ->
                        VaultPublicStore.deleteOne(context, file)
                }
            }
            // 半成品清理完再合并锁着移入的条目，免得它们被当孤儿找回
            mergeLockedEntries(context)

            val privateBlobIds = blobsDir(context).listFiles()
                ?.map { it.name.removeSuffix(".enc") }?.toSet() ?: emptySet()
            val publicBlobIds = VaultPublicStore.list(context)
                .filter { !it.pending }
                .mapNotNull { VaultPublicNames.blobEntryId(it.name) }
                .toSet()
            val blobIds = privateBlobIds + publicBlobIds
            val tempNames = tmpDir(context).listFiles()?.map { it.name }?.toSet() ?: emptySet()
            val pendingNames = pendingDir(context).listFiles()?.map { it.name }?.toSet() ?: emptySet()
            val currentJournal = readJournal(context)
            val actions = planVaultRecovery(
                currentJournal, entriesCache.map { it.id }.toSet(), blobIds,
                tempNames, pendingNames, purgeIds,
            )
            val keep = mutableListOf<VaultJournalEntry>()
            // 迁移/清理记录不归这里管，原样保留等各自流程续跑
            keep += currentJournal.filter { it.op == "migrate" || it.op == "purge" }
            val recovered = mutableListOf<VaultEntry>()
            for (action in actions) {
                when (action.type) {
                    VaultRecoveryActionType.DELETE_TEMP ->
                        File(tmpDir(context), action.tempName).delete()
                    VaultRecoveryActionType.REBUILD_ORPHAN -> {
                        if (key != null && entriesCache.none { it.id == action.entryId } &&
                            recovered.none { it.id == action.entryId }
                        ) {
                            rebuildOrphanEntry(context, action.entryId, key)
                                ?.let { recovered += it }
                        }
                    }
                    VaultRecoveryActionType.KEEP_PENDING_IMPORT ->
                        currentJournal.firstOrNull { it.entryId == action.entryId }
                            ?.let { keep += it }
                    VaultRecoveryActionType.KEEP_PENDING_DELETE -> {
                        val entry = currentJournal.firstOrNull { it.entryId == action.entryId }
                        if (entry != null) {
                            // 再试着静默删一次原文件；删不掉就保留记录（文件在保险箱里是安全的，
                            // 只是外面还有一份，界面条目照常显示，用户可手动删外面的）
                            val deleted = entry.originalUri.isBlank() ||
                                tryDeleteOriginalQuiet(context, entry.originalUri)
                            if (!deleted) keep += entry
                        }
                    }
                    VaultRecoveryActionType.DROP_JOURNAL -> Unit
                }
            }
            if (recovered.isNotEmpty()) {
                entriesCache = (recovered + entriesCache)
                    .distinctBy { it.id }
                    .sortedByDescending { it.addedAt }
                if (key != null) saveMeta(context, key)
            }
            writeJournal(context, keep.distinctBy { it.op + ":" + it.entryId })
            refreshEntryAvailability(context)
            // 公共清单包落后/还没有：补同步（旧保险箱第一次解锁就生成，
            // 这样哪怕文件还没搬完，卸载重装也能认领已搬的那部分）
            if (key != null) {
                val bundles = readPublicBundles(context)
                val config = readConfig(context)
                val ours = if (config == null) {
                    null
                } else {
                    bundles.firstOrNull {
                        VaultBundleCodec.matchesConfig(
                            it, config.vaultId, configFingerprint(config),
                        )
                    }
                }
                if (ours == null || ours.generation < metaGeneration) {
                    syncPublicBundle(context, key)
                }
            }
            scheduleMigration(context)
        }
    }

    /**
     * 孤儿加密文件找回：读文件头拿到明文大小，验第一块和最后一块能解开，
     * 就重建一条记录（名字已随清单丢失，只能叫「找回的文件」）。
     * 验不过也不删文件，留着等以后处理。公共/私有两边都找。
     */
    private fun rebuildOrphanEntry(context: Context, id: String, key: ByteArray): VaultEntry? =
        runCatching {
            val publicName = VaultPublicNames.blobName(id)
            val publicFile = VaultPublicStore.find(context, publicName)
                ?.takeIf { !it.pending }
            val private = blobFile(context, id)
            val reader = when {
                publicFile != null -> VaultPublicStore.openRandomReader(context, publicFile)
                private.exists() -> VaultRandomReader.fromFile(private)
                else -> null
            } ?: return null
            reader.use {
                val header = ByteArray(VaultCrypto.HEADER_BYTES)
                reader.readFullyAt(0, header)
                val (baseIv, plainSize) = VaultCrypto.parseHeader(header)
                if (plainSize <= 0) return null
                val chunks = VaultCrypto.chunkCount(plainSize)
                for (index in listOf(0L, chunks - 1).distinct()) {
                    val frameLen = VaultCrypto.chunkPlainLength(plainSize, index) +
                        VaultCrypto.TAG_BYTES
                    val frame = ByteArray(frameLen)
                    reader.readFullyAt(VaultCrypto.frameOffset(index), frame)
                    VaultCrypto.decryptChunk(
                        frame, key, baseIv, index, id.toByteArray(Charsets.UTF_8),
                    )
                }
                VaultEntry(
                    id = id,
                    name = "找回的文件 ${id.take(8)}",
                    kind = VaultKind.FILE,
                    sizeBytes = plainSize,
                    addedAt = (publicFile?.modifiedAt ?: 0).takeIf { it > 0 }
                        ?: private.lastModified().takeIf { it > 0 }
                        ?: System.currentTimeMillis(),
                    storage = if (publicFile != null) "public" else "",
                )
            }
        }.getOrNull()

    // ---- 旧版私有文件迁移到下载/随播 ----

    /** 解锁后后台搬旧文件；已在搬就不重复启动。界面可点重试再调。 */
    internal fun scheduleMigration(context: Context) {
        val ctx = remember(context)
        if (!_unlocked.value) return
        if (migrationState.value.running) return
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { migrateLegacyBlobs(ctx) }
        }
    }

    /**
     * 把还没搬的条目逐个搬到下载/随播。每个条目走状态机：
     * 复制 → 整份哈希校验 → 更新清单（提交）→ 才删私有旧副本。
     * 任一步失败就停在这个条目（私有原件完好、照常可用），
     * 记下原因，下次解锁/点重试从现场状态续跑，不丢不重。
     */
    private suspend fun migrateLegacyBlobs(context: Context) {
        if (!migrationMutex.tryLock()) return
        try {
            if (!_unlocked.value || vaultKey == null) return
            if (publicBundleConflict(context)) {
                migrationState.value = MigrationUiState(
                    error = "下载/随播 里有一份别的隐私空间数据，先处理掉它再搬运，" +
                        "旧文件还在隐私空间里照常可用",
                )
                return
            }
            val todo = entriesCache.filter { entry ->
                entry.storage != "public" || blobFile(context, entry.id).exists()
            }
            if (todo.isEmpty()) {
                migrationState.value = MigrationUiState()
                refreshEntryAvailability(context)
                return
            }
            migrationState.value = MigrationUiState(running = true, total = todo.size)
            var done = 0
            for (entry in todo) {
                if (!_unlocked.value) {
                    // 搬到一半上锁：停在这里，下次解锁续跑
                    migrationState.value = MigrationUiState(done = done, total = todo.size)
                    return
                }
                val failure = migrateOneEntry(context, entry.id)
                if (failure != null) {
                    migrationState.value = if (!_unlocked.value) {
                        MigrationUiState(done = done, total = todo.size)
                    } else {
                        MigrationUiState(
                            done = done, total = todo.size, error = failure,
                        )
                    }
                    refreshEntryAvailability(context)
                    return
                }
                done++
                migrationState.value = MigrationUiState(
                    running = true, done = done, total = todo.size,
                )
            }
            migrationState.value = MigrationUiState(done = done, total = todo.size)
            refreshEntryAvailability(context)
        } finally {
            migrationMutex.unlock()
        }
    }

    /**
     * 搬一个条目，成功返回 null，失败返回给用户看的原因。
     * 状态机循环上限防死循环；每步都按现场重新判定，被杀后重进
     * 也能从任意中间状态续上。
     */
    private suspend fun migrateOneEntry(context: Context, entryId: String): String? {
        val publicName = VaultPublicNames.blobName(entryId)
        repeat(8) {
            if (!_unlocked.value || vaultKey == null) {
                // 上锁后内存清单会被清空，这时绝不能把条目当已删除处理
                return "隐私空间已锁定，搬运暂停，下次解锁继续"
            }
            val entry = entriesCache.firstOrNull { it.id == entryId }
                ?: run {
                    // 条目已被用户删掉：公共副本也清掉，不留孤儿
                    deleteBlobEverywhere(context, entryId)
                    journalRemove(context, entryId, "migrate")
                    return null
                }
            val private = blobFile(context, entryId)
            val privateExists = private.exists()
            val publicFile = VaultPublicStore.find(context, publicName)
            val journalSha = readJournal(context)
                .firstOrNull { it.op == "migrate" && it.entryId == entryId }?.sha ?: ""
            val publicState = when {
                publicFile == null -> VaultPublicBlobState.ABSENT
                publicFile.pending -> VaultPublicBlobState.PENDING
                else -> VaultPublicBlobState.PRESENT_UNVERIFIED
            }
            // 已发布公共副本先整份校验再决定下一步（哈希对私有原件；
            // 私有没了就解密校验）。校验结果喂给状态机。
            val verifiedState = if (publicState == VaultPublicBlobState.PRESENT_UNVERIFIED) {
                val ok = verifyPublicBlob(context, entry, publicFile!!, journalSha)
                if (ok) {
                    VaultPublicBlobState.PRESENT_VERIFIED
                } else {
                    VaultPublicBlobState.PRESENT_MISMATCH
                }
            } else {
                publicState
            }
            when (planVaultMigrationStep(entry.storage, privateExists, verifiedState)) {
                VaultMigrationAction.DONE -> {
                    journalRemove(context, entryId, "migrate")
                    return null
                }
                VaultMigrationAction.REPORT_MISSING -> {
                    // 两边都没完好文件：如实标丢失，记录保留可删，不算搬运失败
                    journalRemove(context, entryId, "migrate")
                    refreshEntryAvailability(context)
                    return null
                }
                VaultMigrationAction.COPY_TO_PUBLIC,
                VaultMigrationAction.DISCARD_PUBLIC_AND_RECOPY -> {
                    copyPrivateBlobToPublic(context, entry)?.let { return it }
                }
                VaultMigrationAction.VERIFY_PUBLIC -> {
                    // 上面已校验过还走到这里说明状态对不上，按失败停下等重试
                    return "「${entry.name}」校验没通过，旧文件还在隐私空间里，下次解锁再试"
                }
                VaultMigrationAction.COMMIT_META,
                VaultMigrationAction.COMMIT_PUBLIC_ONLY -> {
                    commitMigrationMeta(context, entryId)?.let { return it }
                }
                VaultMigrationAction.DELETE_PRIVATE -> {
                    if (!private.delete() && private.exists()) {
                        journalUpsert(
                            context,
                            VaultJournalEntry(
                                op = "migrate", entryId = entryId,
                                phase = "private-delete", sha = journalSha,
                            ),
                        )
                        return "「${entry.name}」已搬到下载/随播，但旧副本没删掉，下次解锁会自动清理"
                    }
                    journalRemove(context, entryId, "migrate")
                    return null
                }
            }
        }
        return "搬运没能完成，旧文件还在隐私空间里，下次解锁再试"
    }

    /**
     * 校验公共副本完好：私有原件还在就整份哈希比对（字节一致即完好）；
     * 私有没了就整份解密校验（GCM 每块都验，哈希和清单记录比对）。
     */
    private fun verifyPublicBlob(
        context: Context,
        entry: VaultEntry,
        publicFile: VaultPublicFile,
        journalSha: String,
    ): Boolean = runCatching {
        val private = blobFile(context, entry.id)
        if (private.exists()) {
            val privateSha = journalSha.ifBlank {
                FileInputStream(private).use { VaultCrypto.sha256Hex(it) }
            }
            val publicSha = VaultPublicStore.openInput(context, publicFile)
                ?.use { VaultCrypto.sha256Hex(it) } ?: return false
            return privateSha == publicSha
        }
        // 私有没了：解密整份校验，顺便和清单里的明文哈希对一下
        val entryKey = entryKeyCopy(context, entry) ?: return false
        try {
            val input = VaultPublicStore.openInput(context, publicFile) ?: return false
            val plainSha = input.use {
                VaultCrypto.decryptStream(it, null, entryKey, entry.id.toByteArray(Charsets.UTF_8))
            }
            val expected = shaCache[entry.id]
            expected == null || expected == plainSha
        } finally {
            entryKey.fill(0)
        }
    }.getOrDefault(false)

    /**
     * 复制私有加密文件到公共文件夹：先记 journal（带原件哈希），
     * 写未发布状态，整份哈希校验通过才发布。失败回滚公共半成品，
     * 私有原件不动。成功返回 null。
     */
    private fun copyPrivateBlobToPublic(context: Context, entry: VaultEntry): String? {
        val private = blobFile(context, entry.id)
        if (!private.exists()) return "「${entry.name}」的旧文件不见了，没法搬运"
        val available = VaultPublicStore.availableBytes(context)
        val needed = private.length() + 16L * 1024 * 1024
        if (available < needed) {
            return "手机剩余空间不够搬运「${entry.name}」" +
                "（需要约 ${formatSize(needed)}），清理一些空间再试，旧文件还在隐私空间里"
        }
        return runCatching {
            val privateSha = FileInputStream(private).use { VaultCrypto.sha256Hex(it) }
            journalUpsert(
                context,
                VaultJournalEntry(
                    op = "migrate", entryId = entry.id,
                    tempName = VaultPublicNames.blobName(entry.id),
                    phase = "copying", sha = privateSha, sizeBytes = private.length(),
                ),
            )
            val writer = VaultPublicStore.createWriter(
                context, VaultPublicNames.blobName(entry.id),
            )
            try {
                writer.output.use { out ->
                    FileInputStream(private).use { input ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            if (!_unlocked.value) {
                                throw IOException("隐私空间已锁定，搬运暂停")
                            }
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                        }
                    }
                    out.flush()
                }
                val publicSha = writer.openInput()?.use { VaultCrypto.sha256Hex(it) }
                if (publicSha != privateSha) {
                    writer.abort()
                    return "「${entry.name}」搬运校验没通过，已放弃这次复制，旧文件还在隐私空间里"
                }
                if (!writer.publish()) {
                    writer.abort()
                    return "「${entry.name}」没能发布到下载/随播，旧文件还在隐私空间里，下次解锁再试"
                }
            } catch (e: Exception) {
                writer.abort()
                throw e
            }
            journalUpsert(
                context,
                VaultJournalEntry(
                    op = "migrate", entryId = entry.id,
                    tempName = VaultPublicNames.blobName(entry.id),
                    phase = "verified", sha = privateSha, sizeBytes = private.length(),
                ),
            )
            null
        }.getOrElse { e ->
            "搬运「${entry.name}」失败：${e.message ?: "未知原因"}，旧文件还在隐私空间里"
        }
    }

    /** 迁移提交点：清单里把存储位置改成公共文件夹并同步清单包。 */
    private suspend fun commitMigrationMeta(context: Context, entryId: String): String? {
        val key = vaultKey ?: return "隐私空间已锁定，搬运暂停，下次解锁继续"
        return runCatching {
            mutex.withLock {
                val index = entriesCache.indexOfFirst { it.id == entryId }
                if (index < 0) {
                    if (!_unlocked.value) {
                        return@withLock "隐私空间已锁定，搬运暂停，下次解锁继续"
                    }
                    // 条目被删了：公共副本清掉
                    deleteBlobEverywhere(context, entryId)
                    journalRemove(context, entryId, "migrate")
                    return@withLock null
                }
                val journalSha = readJournal(context)
                    .firstOrNull { it.op == "migrate" && it.entryId == entryId }?.sha ?: ""
                entriesCache = entriesCache.toMutableList().also {
                    it[index] = it[index].copy(storage = "public", missing = false)
                }
                saveMeta(context, key)
                journalUpsert(
                    context,
                    VaultJournalEntry(
                        op = "migrate", entryId = entryId,
                        phase = "private-delete", sha = journalSha,
                    ),
                )
                null
            }
        }.getOrElse { e ->
            "更新清单失败：${e.message ?: "未知原因"}，旧文件还在隐私空间里，下次解锁再试"
        }
    }

    // ---- 对外：状态与解锁 ----

    fun isSetup(context: Context): Boolean {
        remember(context)
        return configFile(context).exists() && readConfig(context) != null
    }

    fun lockoutRemainingMs(): Long {
        val ctx = appContext ?: return 0
        val config = readConfig(ctx) ?: return 0
        return (config.lockoutUntil - System.currentTimeMillis()).coerceAtLeast(0)
    }

    private fun pinProblem(pin: String): String? = when {
        pin.length < MIN_PIN -> "密码至少 $MIN_PIN 位数字"
        pin.length > MAX_PIN -> "密码最多 $MAX_PIN 位数字"
        !pin.all { it.isDigit() } -> "密码只能是数字"
        else -> null
    }

    /** 首次设置密码。设置成功即解锁。忘记密码里面的文件找不回来（没有后门）。 */
    suspend fun setup(context: Context, pin: String): Result<Unit> = withContext(Dispatchers.IO) {
        val ctx = remember(context)
        pinProblem(pin)?.let { return@withContext Result.failure(IllegalArgumentException(it)) }
        if (isSetup(ctx)) {
            return@withContext Result.failure(IllegalStateException("隐私空间已经设置过了"))
        }
        // 公共文件夹里有旧隐私空间：有清单包就先认领，只有加密文件
        // 没清单包就只能先放弃删除。直接重新设置会换钥匙，
        // 旧文件永远解不开，还可能覆盖旧清单包，拒绝。
        when (publicClaimDecision(ctx)) {
            VaultClaimDecision.CLAIMABLE -> return@withContext Result.failure(
                IllegalStateException(
                    "下载/随播 里有以前的隐私空间，输原来的密码就能认领回来，不用重新设置",
                ),
            )
            VaultClaimDecision.ORPHAN_BLOBS_ONLY -> return@withContext Result.failure(
                IllegalStateException(
                    "下载/随播 里有以前的加密文件但清单不见了，解不开。" +
                        "先在隐私空间页放弃删除它们，再重新设置",
                ),
            )
            else -> Unit
        }
        if (metaFile(ctx).exists() ||
            (blobsDir(ctx).listFiles()?.isNotEmpty() == true)
        ) {
            // 配置丢了但加密文件还在：重新设置会换钥匙，旧文件永远解不开，拒绝
            return@withContext Result.failure(
                IllegalStateException("隐私空间数据还在但配置丢失，不能重新设置，请先别清数据"),
            )
        }
        runCatching {
            mutex.withLock {
                val key = VaultCrypto.randomBytes(32)
                val salt = VaultCrypto.randomBytes(16)
                val kek = VaultCrypto.deriveKek(pin, salt)
                val (iv, wrapped) = VaultCrypto.wrapKey(kek, key)
                kek.fill(0)
                writeConfig(
                    ctx,
                    Config(
                        salt = salt, pinWrapIv = iv, pinWrappedKey = wrapped,
                        vaultId = UUID.randomUUID().toString(),
                    ),
                )
                vaultKey = key
                pendingKeyWipe = false
                entriesCache = emptyList()
                shaCache = emptyMap()
                metaGeneration = 0
                // saveMeta 会把清单包同步到下载/随播，卸载重装能认领
                saveMeta(ctx, key)
                _unlocked.value = true
                entriesVersion.intValue++
                recover(ctx)
            }
            // 没设置时下载直达的待存入文件，设置完就自动存进来
            processPendingImportsAsync(ctx)
            Unit
        }
    }

    /**
     * 用密码解锁。输错会累计：错满 5 次开始等待（30 秒起，每次翻倍，最多半小时），
     * 等待期间直接拒绝并在错误信息里写明还要等几秒。计数存盘，重启 App 也躲不掉。
     */
    suspend fun unlockWithPin(context: Context, pin: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val ctx = remember(context)
            val config = readConfig(ctx)
                ?: return@withContext Result.failure(IllegalStateException("还没有设置隐私空间密码"))
            val waitMs = config.lockoutUntil - System.currentTimeMillis()
            if (waitMs > 0) {
                val sec = (waitMs + 999) / 1000
                return@withContext Result.failure(
                    IllegalStateException("输错太多次了，请等 $sec 秒再试"),
                )
            }
            val kek = VaultCrypto.deriveKek(pin, config.salt)
            val key = runCatching {
                VaultCrypto.unwrapKey(kek, config.pinWrapIv, config.pinWrappedKey)
            }.getOrNull()
            kek.fill(0)
            if (key == null) {
                config.failCount += 1
                val waitSec = vaultLockoutWaitSec(config.failCount)
                if (waitSec > 0) {
                    config.lockoutUntil = System.currentTimeMillis() + waitSec * 1000
                    writeConfig(ctx, config)
                    return@withContext Result.failure(
                        IllegalStateException("密码不对，输错太多次了，请等 $waitSec 秒再试"),
                    )
                }
                writeConfig(ctx, config)
                val left = 5 - config.failCount
                return@withContext Result.failure(
                    IllegalStateException("密码不对，再错 $left 次就要等一会儿了"),
                )
            }
            runCatching {
                mutex.withLock {
                    config.failCount = 0
                    config.lockoutUntil = 0
                    writeConfig(ctx, config)
                    vaultKey = key
                    pendingKeyWipe = false
                    loadMeta(ctx, key)
                    _unlocked.value = true
                    entriesVersion.intValue++
                    recover(ctx)
                }
                Unit
            }.onFailure { key.fill(0) }
                .also { if (it.isSuccess) processPendingImportsAsync(ctx) }
        }

    /** 改密码：验证旧密码后换个包法，文件本身不用重新加密。 */
    suspend fun changePin(context: Context, oldPin: String, newPin: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val ctx = remember(context)
            pinProblem(newPin)?.let {
                return@withContext Result.failure(IllegalArgumentException(it))
            }
            val config = readConfig(ctx)
                ?: return@withContext Result.failure(IllegalStateException("还没有设置隐私空间密码"))
            val waitMs = config.lockoutUntil - System.currentTimeMillis()
            if (waitMs > 0) {
                val sec = (waitMs + 999) / 1000
                return@withContext Result.failure(
                    IllegalStateException("输错太多次了，请等 $sec 秒再试"),
                )
            }
            val oldKek = VaultCrypto.deriveKek(oldPin, config.salt)
            val key = runCatching {
                VaultCrypto.unwrapKey(oldKek, config.pinWrapIv, config.pinWrappedKey)
            }.getOrNull()
            oldKek.fill(0)
            if (key == null) {
                config.failCount += 1
                val waitSec = vaultLockoutWaitSec(config.failCount)
                if (waitSec > 0) {
                    config.lockoutUntil = System.currentTimeMillis() + waitSec * 1000
                }
                writeConfig(ctx, config)
                return@withContext Result.failure(IllegalStateException("旧密码不对"))
            }
            runCatching {
                mutex.withLock {
                    val oldFingerprint = configFingerprint(config)
                    val salt = VaultCrypto.randomBytes(16)
                    val kek = VaultCrypto.deriveKek(newPin, salt)
                    val (iv, wrapped) = VaultCrypto.wrapKey(kek, key)
                    kek.fill(0)
                    config.salt = salt
                    config.pinWrapIv = iv
                    config.pinWrappedKey = wrapped
                    config.failCount = 0
                    config.lockoutUntil = 0
                    writeConfig(ctx, config)
                    // 新密码的包裹必须同步进公共清单包，不然卸载重装后
                    // 旧密码还能认领。锁着改密码时清单不在内存，
                    // 从私有清单文件读出来同步，不动解锁状态。
                    if (_unlocked.value) {
                        saveMeta(ctx, key)
                    } else {
                        val privateMeta = runCatching {
                            val plain = VaultCrypto.decryptBytes(
                                key, metaFile(ctx).readBytes(),
                            )
                            val json = String(plain, Charsets.UTF_8)
                            VaultCrypto.entriesFromJson(json) to
                                VaultCrypto.metaGenerationFromJson(json)
                        }.getOrNull()
                        if (privateMeta != null) {
                            syncPublicBundle(
                                ctx, key,
                                entries = privateMeta.first.first,
                                sha = privateMeta.first.second,
                                generation = privateMeta.second + 1,
                            )
                        } else {
                            // 私有清单也读不到：只换清单包里的密码包裹，
                            // 清单内容原样保留，绝不拿空清单覆盖
                            syncPublicBundlePreservingMeta(ctx, key, oldFingerprint)
                        }
                    }
                }
                Unit
            }.also {
                // 已解锁时 vaultKey 是另一份数组，这里这份用完就销毁
                if (vaultKey !== key) key.fill(0)
            }
        }

    // ---- 卸载重装认领 / 放弃旧隐私空间 ----

    /**
     * 现在该走哪条路：已设置正常解锁 / 公共文件夹有清单包可认领 /
     * 只有加密文件没清单包 / 什么都没有首次设置。界面进隐私空间页时查。
     */
    internal fun publicClaimDecision(context: Context): VaultClaimDecision {
        val ctx = remember(context)
        val hasBundle = readPublicBundles(ctx).isNotEmpty()
        val blobCount = VaultPublicStore.list(ctx).count {
            !it.pending && VaultPublicNames.blobEntryId(it.name) != null
        }
        return decideVaultClaim(isSetup(ctx), hasBundle, blobCount)
    }

    private class ClaimState(
        var fingerprint: String = "",
        var failCount: Int = 0,
        var lockoutUntil: Long = 0,
    )

    private fun readClaimState(context: Context): ClaimState = runCatching {
        val file = claimStateFile(context)
        if (!file.exists()) return ClaimState()
        val root = JsonMini.parse(file.readText()) as? Map<*, *> ?: return ClaimState()
        ClaimState(
            fingerprint = root["fingerprint"] as? String ?: "",
            failCount = (root["failCount"] as? Number)?.toInt() ?: 0,
            lockoutUntil = (root["lockoutUntil"] as? Number)?.toLong() ?: 0,
        )
    }.getOrDefault(ClaimState())

    private fun writeClaimState(context: Context, state: ClaimState) {
        runCatching {
            atomicWrite(
                claimStateFile(context),
                JsonMini.write(
                    linkedMapOf<String, Any?>(
                        "fingerprint" to state.fingerprint,
                        "failCount" to state.failCount,
                        "lockoutUntil" to state.lockoutUntil,
                    ),
                ).toByteArray(Charsets.UTF_8),
            )
        }
    }

    /**
     * 认领下载/随播 里的旧隐私空间：输原来的密码，解开清单包里的
     * 保险箱钥匙和加密清单，把配置写回本机并解锁。指纹包裹绑旧安装的
     * 系统钥匙串、已经失效，认领后输密码进去可重新开启指纹解锁。
     * 输错同样累计等待，计数存私有目录，重启也躲不掉。
     * 成功返回提示文案（清单坏了靠孤儿找回时会说明），失败抛错信息。
     */
    suspend fun claimWithPin(context: Context, pin: String): Result<String> =
        withContext(Dispatchers.IO) {
            val ctx = remember(context)
            if (isSetup(ctx)) {
                return@withContext Result.failure(
                    IllegalStateException("本机已经有隐私空间了，直接解锁即可"),
                )
            }
            val bundles = readPublicBundles(ctx)
            if (bundles.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("下载/随播 里没有找到以前的隐私空间清单"),
                )
            }
            val state = readClaimState(ctx)
            val bundleFingerprint = bundles.first().configFingerprint
            if (state.fingerprint != bundleFingerprint) {
                state.fingerprint = bundleFingerprint
                state.failCount = 0
                state.lockoutUntil = 0
            }
            val waitMs = state.lockoutUntil - System.currentTimeMillis()
            if (waitMs > 0) {
                val sec = (waitMs + 999) / 1000
                return@withContext Result.failure(
                    IllegalStateException("输错太多次了，请等 $sec 秒再试"),
                )
            }
            // 只认代次最新的清单包：备份包里可能是改密码前的旧包裹，
            // 拿旧密码认领备份会让旧密码复活、还丢新条目。
            // 最新包密码对但清单坏了时，才用同密码包裹的备份包补清单。
            var claimedKey: ByteArray? = null
            var claimedBundle: VaultBundle? = null
            var claimedEntries: List<VaultEntry> = emptyList()
            var claimedSha: Map<String, String> = emptyMap()
            var claimedGeneration = 0L
            var metaRecovered = false
            val newest = bundles.first()
            val kek = VaultCrypto.deriveKek(pin, newest.salt)
            val newestKey = runCatching {
                VaultCrypto.unwrapKey(kek, newest.pinWrapIv, newest.pinWrappedKey)
            }.getOrNull()
            kek.fill(0)
            if (newestKey != null) {
                claimedKey = newestKey
                claimedBundle = newest
                claimedGeneration = newest.generation
                for (bundle in bundles) {
                    if (bundle.configFingerprint != newest.configFingerprint) continue
                    val parsed = runCatching {
                        val plain = VaultCrypto.decryptBytes(
                            newestKey, bundle.metaEncrypted,
                        )
                        val json = String(plain, Charsets.UTF_8)
                        VaultCrypto.entriesFromJson(json) to
                            VaultCrypto.metaGenerationFromJson(json)
                    }.getOrNull() ?: continue
                    claimedEntries = parsed.first.first
                    claimedSha = parsed.first.second
                    claimedGeneration = maxOf(newest.generation, parsed.second)
                    metaRecovered = true
                    break
                }
            }
            val key = claimedKey
            val bundle = claimedBundle
            if (key == null || bundle == null) {
                state.failCount += 1
                val waitSec = vaultLockoutWaitSec(state.failCount)
                if (waitSec > 0) {
                    state.lockoutUntil = System.currentTimeMillis() + waitSec * 1000
                    writeClaimState(ctx, state)
                    return@withContext Result.failure(
                        IllegalStateException("密码不对，输错太多次了，请等 $waitSec 秒再试"),
                    )
                }
                writeClaimState(ctx, state)
                val left = 5 - state.failCount
                return@withContext Result.failure(
                    IllegalStateException("密码不对，再错 $left 次就要等一会儿了"),
                )
            }
            runCatching {
                mutex.withLock {
                    writeConfig(
                        ctx,
                        Config(
                            salt = bundle.salt,
                            pinWrapIv = bundle.pinWrapIv,
                            pinWrappedKey = bundle.pinWrappedKey,
                            // 指纹包裹不认领：绑旧安装钥匙串，解不开
                            rsaPublicKey = bundle.rsaPublicKey,
                            rsaPrivateWrapIv = bundle.rsaPrivateWrapIv,
                            rsaPrivateWrapped = bundle.rsaPrivateWrapped,
                            vaultId = bundle.vaultId.ifBlank {
                                UUID.randomUUID().toString()
                            },
                        ),
                    )
                    vaultKey = key
                    pendingKeyWipe = false
                    entriesCache = claimedEntries.sortedByDescending { it.addedAt }
                    shaCache = claimedSha
                    metaGeneration = claimedGeneration
                    claimStateFile(ctx).delete()
                    // 落私有清单并把清单包重写一遍（主包坏了靠备份认领时修复主包）
                    saveMeta(ctx, key)
                    _unlocked.value = true
                    entriesVersion.intValue++
                    recover(ctx)
                }
                if (metaRecovered) {
                    "已认领回原来的隐私空间"
                } else {
                    "已认领，清单损坏已按加密文件找回，文件名可能对不上"
                }
            }.onFailure { key.fill(0) }
                .also { if (it.isSuccess) processPendingImportsAsync(ctx) }
        }

    /**
     * 放弃隐私空间：删掉下载/随播 里的全部加密文件和清单包，
     * 以及本机配置/旧副本，之后可以重新设置。忘记密码时的出路，
     * 不可恢复。解锁状态下不允许（防误触，界面只在锁定/认领页给入口）。
     */
    suspend fun abandonVault(context: Context): Result<Int> =
        withContext(Dispatchers.IO) {
            val ctx = remember(context)
            if (_unlocked.value) {
                return@withContext Result.failure(
                    IllegalStateException("先锁定隐私空间，再放弃删除"),
                )
            }
            runCatching {
                // 等正在搬运的停下来（上锁后复制会很快中止），
                // 免得删完又被搬运写回来一份
                migrationMutex.withLock {
                mutex.withLock {
                    var removed = 0
                    for (file in VaultPublicStore.list(ctx)) {
                        if (VaultPublicStore.deleteOne(ctx, file)) removed++
                    }
                    // 私有目录整份清掉（配置/清单/旧副本/journal/待存入/临时文件）
                    vaultDir(ctx).listFiles()?.forEach { it.deleteRecursively() }
                    entriesCache = emptyList()
                    shaCache = emptyMap()
                    metaGeneration = 0
                    migrationState.value = MigrationUiState()
                    publicBundleError.value = ""
                    entriesVersion.intValue++
                    removed
                }
                }
            }
        }

    @Volatile private var lockGraceToken = 0

    /**
     * 锁定：界面立即锁上、清空列表、删明文临时文件和封面缓存。
     * 钥匙销毁稍等一小会儿：点视频播放时界面先离开（触发锁定）、播放器
     * 随后才打开解密数据源，立刻销毁钥匙会让播放失败。宽限期内只有
     * 播放数据源能用钥匙（列表/存入/移出都已拒绝），数据源打开后改为
     * 播放结束再销毁；没人来播，15 秒后自动销毁。
     */
    fun lock() {
        cancelBiometricPrompt()
        _unlocked.value = false
        // 注意：这里不能清 entriesCache。移入进行中被锁定时，saveMeta 靠它
        // 写清单，清掉会把清单覆盖成只剩新文件、旧条目全丢（随后被当孤儿）。
        // entries() 已按 _unlocked 把关，界面看不到；钥匙销毁时再清。
        entriesVersion.intValue++
        coverCache.evictAll()
        pendingKeyWipe = true
        val token = ++lockGraceToken
        Thread {
            Thread.sleep(15_000)
            synchronized(this) {
                if (token == lockGraceToken && openDataSources == 0 &&
                    playbackSessions == 0 && !_unlocked.value
                ) {
                    wipeKeyLocked()
                }
            }
        }.apply { isDaemon = true }.start()
        appContext?.let { clearTempFiles(it) }
    }

    /** 调用方须持有 synchronized(this)。 */
    private fun wipeKeyLocked() {
        vaultKey?.fill(0)
        vaultKey = null
        pendingKeyWipe = false
        entriesCache = emptyList()
        shaCache = emptyMap()
        metaGeneration = 0
    }

    internal fun isPlaybackActive(): Boolean = playbackSessions > 0

    /** 开始播隐私空间视频前调用（离开隐私空间页触发的 lock 不会销毁钥匙）。 */
    internal fun beginPlaybackSession() {
        synchronized(this) { playbackSessions++ }
    }

    /** 播放页退出时调用；已锁定且没数据源开着才真正销毁钥匙。 */
    internal fun endPlaybackSession() {
        synchronized(this) {
            playbackSessions = (playbackSessions - 1).coerceAtLeast(0)
            if (playbackSessions == 0 && openDataSources == 0 &&
                pendingKeyWipe && !_unlocked.value
            ) {
                wipeKeyLocked()
            }
        }
    }

    internal fun onDataSourceOpened() {
        synchronized(this) { openDataSources++ }
    }

    internal fun onDataSourceClosed() {
        synchronized(this) {
            openDataSources = (openDataSources - 1).coerceAtLeast(0)
            // 播放会话中数据源关开是常事（探测/拖进度/切解码），不能销毁钥匙
            if (openDataSources == 0 && playbackSessions == 0 && pendingKeyWipe) {
                wipeKeyLocked()
            }
        }
    }

    /** 当前钥匙的副本（调用方用完销毁）；没解锁返回 null。 */
    private fun keyCopy(): ByteArray? =
        if (_unlocked.value) vaultKey?.copyOf() else null

    fun entries(): List<VaultEntry> =
        if (_unlocked.value) entriesCache else emptyList()

    /** 播放器续播用：只返回位置/时长，不暴露标题。播放会话中即使界面已离开也能读。 */
    fun progressForEntry(entryId: String): Pair<Long, Long>? {
        if (!_unlocked.value && playbackSessions == 0) return null
        val entry = entriesCache.firstOrNull { it.id == entryId } ?: return null
        if (entry.progressPositionMs <= 0) return null
        val duration = if (entry.progressDurationMs > 0) {
            entry.progressDurationMs
        } else {
            entry.durationMs
        }
        return entry.progressPositionMs to duration
    }

    /**
     * 保存隐私空间观看进度到加密清单。播放中先更新内存、最多每 10 秒落盘一次；
     * 退出/切后台/播完时 forcePersist=true 立刻落盘。看完或刚开始就清掉进度。
     */
    fun updatePlaybackProgress(
        context: Context,
        entryId: String,
        positionMs: Long,
        durationMs: Long,
        forcePersist: Boolean = false,
    ): Boolean = synchronized(this) {
        val ctx = remember(context)
        val key = vaultKey ?: return@synchronized false
        if (!_unlocked.value && playbackSessions == 0) return@synchronized false
        val index = entriesCache.indexOfFirst { it.id == entryId }
        if (index < 0) return@synchronized false
        val old = entriesCache[index]
        val total = if (durationMs > 0) durationMs else old.durationMs
        val clear = positionMs <= 1_000 || isFinished(positionMs, total)
        val now = System.currentTimeMillis()
        val updated = old.copy(
            durationMs = if (total > 0) total else old.durationMs,
            progressPositionMs = if (clear) 0 else positionMs,
            progressDurationMs = if (clear) 0 else total,
            progressUpdatedAt = if (clear) 0 else now,
        )
        if (updated.progressPositionMs == old.progressPositionMs &&
            updated.progressDurationMs == old.progressDurationMs &&
            updated.durationMs == old.durationMs
        ) {
            return@synchronized true
        }
        entriesCache = entriesCache.toMutableList().also { it[index] = updated }
        val lastPersist = lastProgressPersistAt[entryId] ?: 0L
        if (forcePersist || clear || now - lastPersist >= 10_000) {
            // 播放中每 10 秒只写私有清单，退出/播完才同步公共清单包
            saveMeta(ctx, key, syncPublic = forcePersist || clear)
            lastProgressPersistAt[entryId] = now
        } else {
            entriesVersion.intValue++
        }
        true
    }

    /**
     * 把旧版本存在普通播放记录里的隐私进度迁进加密清单。
     * 调用方确认成功后会删掉普通记录里的明文标题。
     */
    fun importLegacyProgress(context: Context, records: List<ProgressRecord>): Boolean =
        synchronized(this) {
            val ctx = remember(context)
            val key = vaultKey ?: return@synchronized false
            if (!_unlocked.value) return@synchronized false
            var changed = false
            val next = entriesCache.toMutableList()
            for (record in records) {
                val entryId = record.item.id.removePrefix("vault:")
                val index = next.indexOfFirst { it.id == entryId }
                if (index < 0) continue
                val old = next[index]
                val total = if (record.durationMs > 0) record.durationMs else old.durationMs
                if (record.positionMs <= 1_000 || isFinished(record.positionMs, total)) continue
                if (old.progressUpdatedAt >= record.lastPlayedAt &&
                    old.progressPositionMs > 0
                ) {
                    continue
                }
                next[index] = old.copy(
                    durationMs = if (total > 0) total else old.durationMs,
                    progressPositionMs = record.positionMs,
                    progressDurationMs = total,
                    progressUpdatedAt = record.lastPlayedAt,
                )
                changed = true
            }
            if (changed) {
                entriesCache = next
                saveMeta(ctx, key)
            }
            true
        }

    // ---- 指纹/面容解锁（系统钥匙串包同一把保险箱钥匙） ----

    private fun biometricHardwareOk(context: Context): Boolean =
        runCatching {
            BiometricManager.from(context)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)

    /** 能不能用指纹解锁：已经开通过 + 手机有可用的强生物识别。 */
    fun biometricAvailable(context: Context): Boolean {
        val ctx = remember(context)
        val config = readConfig(ctx) ?: return false
        if (config.bioWrappedKey == null || config.bioWrapIv == null) return false
        return biometricHardwareOk(ctx)
    }

    private fun bioSecretKey(): javax.crypto.SecretKey? {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (keyStore.getEntry(BIO_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    /**
     * 准备指纹解锁用的解密器，交给界面的指纹弹窗（CryptoObject）。
     * 没开通、或新录了指纹导致旧钥匙作废时返回 null（作废的记录会清掉，
     * 用密码解锁后可重新开通）。
     */
    fun biometricCipher(context: Context): Cipher? {
        val ctx = remember(context)
        val config = readConfig(ctx) ?: return null
        val iv = config.bioWrapIv ?: return null
        if (config.bioWrappedKey == null) return null
        return try {
            val key = bioSecretKey() ?: return null
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            }
        } catch (e: KeyPermanentlyInvalidatedException) {
            config.bioWrapIv = null
            config.bioWrappedKey = null
            runCatching { writeConfig(ctx, config) }
            null
        } catch (e: Exception) {
            null
        }
    }

    /** 指纹验证通过后调用：用弹窗里那把已授权的解密器解出保险箱钥匙。 */
    fun completeBiometricUnlock(cipher: Cipher): Boolean {
        val ctx = appContext ?: return false
        val config = readConfig(ctx) ?: return false
        val wrapped = config.bioWrappedKey ?: return false
        val key = runCatching { cipher.doFinal(wrapped) }.getOrNull() ?: return false
        return runCatching {
            config.failCount = 0
            config.lockoutUntil = 0
            writeConfig(ctx, config)
            vaultKey = key
            pendingKeyWipe = false
            loadMeta(ctx, key)
            _unlocked.value = true
            entriesVersion.intValue++
            recover(ctx)
            processPendingImportsAsync(ctx)
            true
        }.getOrElse {
            key.fill(0)
            false
        }
    }

    /**
     * 开通指纹解锁（要在已解锁状态下调用）。系统要求加密这一步也得先验证指纹，
     * 所以这里会弹出指纹验证框；context 必须是界面（FragmentActivity）。
     * 返回 true 表示验证框已弹出，结果通过 enrollDoneCallback 通知界面。
     */
    fun enrollBiometric(context: Context): Boolean {
        val ctx = remember(context)
        val key = keyCopy() ?: return false
        if (!biometricHardwareOk(ctx)) {
            key.fill(0)
            return false
        }
        val activity = context as? FragmentActivity ?: run {
            key.fill(0)
            return false
        }
        return try {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (keyStore.containsAlias(BIO_ALIAS)) keyStore.deleteEntry(BIO_ALIAS)
            val generator = javax.crypto.KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
            )
            generator.init(
                KeyGenParameterSpec.Builder(
                    BIO_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(true)
                    .setInvalidatedByBiometricEnrollment(true)
                    .build(),
            )
            val bioKey = generator.generateKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, bioKey)
            val promptRef = arrayOfNulls<BiometricPrompt>(1)
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: BiometricPrompt.AuthenticationResult,
                    ) {
                        promptRef[0]?.let { unregisterBiometricPrompt(it) }
                        val ok = runCatching {
                            val authorized = result.cryptoObject?.cipher ?: cipher
                            val wrapped = authorized.doFinal(key)
                            val config = readConfig(ctx)
                                ?: throw IllegalStateException("隐私空间还没设置")
                            config.bioWrapIv = authorized.iv
                            config.bioWrappedKey = wrapped
                            writeConfig(ctx, config)
                            true
                        }.getOrDefault(false)
                        key.fill(0)
                        enrollDoneCallback?.invoke(ok)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        promptRef[0]?.let { unregisterBiometricPrompt(it) }
                        key.fill(0)
                        enrollDoneCallback?.invoke(false)
                    }
                },
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("开启指纹解锁")
                .setSubtitle("验证指纹后，以后就能用指纹打开隐私空间")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButtonText("取消")
                .build()
            promptRef[0] = prompt
            registerBiometricPrompt(prompt)
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
            true
        } catch (e: Exception) {
            cancelBiometricPrompt()
            key.fill(0)
            false
        }
    }

    // ---- 存入 ----

    private sealed interface DeleteOriginalOutcome {
        data object Deleted : DeleteOriginalOutcome
        data class NeedConsent(val sender: IntentSender) : DeleteOriginalOutcome
        data class Failed(val message: String) : DeleteOriginalOutcome
    }

    private fun querySize(context: Context, uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L } ?: 0L
    }.getOrDefault(0)

    private fun sourceFileOf(item: VaultImportItem): File? {
        if (item.originalPath.isNotBlank()) return File(item.originalPath)
        val uri = item.uriString
        return when {
            uri.startsWith("file://") -> runCatching { File(Uri.parse(uri).path ?: "") }.getOrNull()
            uri.startsWith("/") -> File(uri)
            else -> null
        }
    }

    /**
     * 存入一个文件：查空间 -> 加密写进下载/随播（未发布状态）->
     * 解密校验完整性 -> 发布 -> 记入清单 -> 最后才删原文件。
     * 任何一步失败，原文件都原样不动。
     * 删原文件需要用户在系统弹窗里同意时返回 NeedDeleteConsent，
     * 界面拿到结果后必须调用 confirmDeleteOriginal（拒绝会回滚加密副本）。
     */
    /**
     * 存入：已解锁走原路径；锁着也能存——用公钥包每文件随机密钥真加密，
     * 全程不弹指纹、不输密码，解锁后自动合并进清单就能看。
     * 还没设置过隐私空间（没有公钥）时才需要先设置。
     */
    suspend fun importItem(
        context: Context, item: VaultImportItem, deleteOriginal: Boolean = true,
    ): VaultImportResult = withContext(Dispatchers.IO) {
        val ctx = remember(context)
        val unlockedKey = keyCopy()
        if (unlockedKey != null) {
            try {
                return@withContext mutex.withLock {
                    importItemLocked(ctx, item, deleteOriginal, unlockedKey)
                }
            } finally {
                unlockedKey.fill(0)
            }
        }
        val publicKey = readConfig(ctx)?.rsaPublicKey
            ?: return@withContext VaultImportResult.Failure(
                when {
                    isSetup(ctx) -> "先解锁一次隐私空间开通免密移入，之后锁着也能移"
                    publicClaimDecision(ctx) == VaultClaimDecision.CLAIMABLE ->
                        "下载/随播 里有以前的隐私空间，先到隐私空间页输原密码认领回来"
                    else -> "请先设置隐私空间密码"
                },
            )
        val fileKey = VaultCrypto.randomBytes(32)
        try {
            val wrapped = VaultCrypto.rsaWrapFileKey(publicKey, fileKey)
            mutex.withLock {
                importItemLocked(
                    ctx, item, deleteOriginal, fileKey,
                    wrappedFileKey = b64(wrapped), lockedMode = true,
                    rsaPublicKey = publicKey,
                )
            }
        } catch (e: Exception) {
            VaultImportResult.Failure("存入失败：${e.message ?: "未知原因"}，原文件没有动")
        } finally {
            fileKey.fill(0)
        }
    }

    private fun importItemLocked(
        context: Context, item: VaultImportItem, deleteOriginal: Boolean, key: ByteArray,
        wrappedFileKey: String = "", lockedMode: Boolean = false,
        rsaPublicKey: ByteArray? = null,
    ): VaultImportResult {
        if (publicBundleConflict(context)) {
            return VaultImportResult.Failure(
                "下载/随播 里有一份别的隐私空间数据，先处理掉它再存入，原文件没有动",
            )
        }
        val sourceFile = sourceFileOf(item)
        val uri = runCatching { Uri.parse(item.uriString) }.getOrNull()
        val size = when {
            sourceFile != null && sourceFile.exists() -> sourceFile.length()
            item.sizeBytes > 0 -> item.sizeBytes
            uri != null && uri.scheme == "content" -> querySize(context, uri)
            else -> 0L
        }
        if (size <= 0) {
            return VaultImportResult.Failure("找不到这个文件，或者文件是空的，没有存入")
        }
        // 空间检查：加密副本和原文件会短暂共存，要留够地方
        val available = VaultPublicStore.availableBytes(context)
        val needed = (size * 1.05).toLong() + 16L * 1024 * 1024
        if (available < needed) {
            return VaultImportResult.Failure(
                "手机剩余空间不够（需要约 ${formatSize(needed)}，只剩 ${formatSize(available)}），" +
                    "清理一些空间再试，原文件没有动",
            )
        }

        val id = UUID.randomUUID().toString()
        val publicName = VaultPublicNames.blobName(id)
        // 存入前的清单快照：清单没落盘就失败时按它回滚；存入途中被锁定并
        // 销毁钥匙会清空内存清单，落盘时靠快照把旧条目补回来，不丢清单
        val baseEntries = entriesCache
        val baseSha = shaCache
        var metaSaved = false
        var writer: VaultPublicWriter? = null
        return try {
            journalUpsert(
                context,
                VaultJournalEntry(
                    op = "import", entryId = id, tempName = publicName,
                    phase = "encrypting", originalUri = item.uriString,
                ),
            )
            val input: InputStream = when {
                sourceFile != null && sourceFile.exists() -> FileInputStream(sourceFile)
                uri != null -> context.contentResolver.openInputStream(uri)
                    ?: throw IOException("打不开这个文件")
                else -> throw IOException("打不开这个文件")
            }
            val publicWriter = VaultPublicStore.createWriter(context, publicName)
            writer = publicWriter
            val plainSha = input.use { stream ->
                publicWriter.output.use { out ->
                    val sha = VaultCrypto.encryptStream(
                        stream, out, key, id.toByteArray(Charsets.UTF_8), size,
                    )
                    out.flush()
                    sha
                }
            }
            // 完整性校验：把加密副本完整解密一遍（不落盘），对不上就放弃。
            // 先在未发布状态校验；个别系统读不了未发布文件就先发布再校验，
            // 校验不过照样删掉回滚，原文件始终没动。
            var verifyInput = publicWriter.openInput()
            if (verifyInput == null) {
                if (!publicWriter.publish()) {
                    throw IOException("没能发布到下载/随播")
                }
                verifyInput = VaultPublicStore.openInputByName(context, publicName)
                    ?: throw IOException("存入后读不回加密文件")
            }
            val verifySha = verifyInput.use { stream ->
                VaultCrypto.decryptStream(stream, null, key, id.toByteArray(Charsets.UTF_8))
            }
            if (verifySha != plainSha) {
                publicWriter.abort()
                VaultPublicStore.delete(context, publicName)
                journalRemove(context, id, "import")
                return VaultImportResult.Failure("存入时校验没通过，已放弃，原文件没有动")
            }
            if (!publicWriter.publish()) {
                throw IOException("没能发布到下载/随播")
            }
            val entry = VaultEntry(
                id = id,
                name = item.name.ifBlank { "未命名文件" },
                kind = item.kind,
                sizeBytes = size,
                durationMs = item.durationMs,
                width = item.width,
                height = item.height,
                mimeType = item.mimeType,
                originalPath = item.originalPath.ifBlank { sourceFile?.absolutePath ?: "" },
                addedAt = System.currentTimeMillis(),
                wrappedFileKey = wrappedFileKey,
                storage = "public",
            )
            // 顺序不能乱：加密校验已通过 -> 清单落盘 -> 最后才删原文件。
            // 清单落盘前任何失败都回滚加密副本，原文件原样不动（见 catch）。
            if (lockedMode) {
                // 锁着：清单是加密的写不了，条目记录混合加密放公共文件夹，
                // 解锁/认领时合并进清单。记录落盘后才删原文件，顺序不变。
                val public = rsaPublicKey ?: readConfig(context)?.rsaPublicKey
                    ?: throw IOException("隐私空间公钥不见了")
                val record = VaultLockedRecordCodec.encode(entry, plainSha, public)
                if (!VaultPublicStore.writeBytes(
                        context, VaultPublicNames.lockedRecordName(id), record,
                    )
                ) {
                    throw IOException("条目记录没能写进下载/随播")
                }
            } else {
                entriesCache = listOf(entry) +
                    entriesCache.filter { it.id != id }
                        .ifEmpty { baseEntries.filter { it.id != id } }
                shaCache = baseSha + shaCache + (id to plainSha)
                saveMeta(context, key)
            }
            metaSaved = true

            if (!deleteOriginal) {
                journalRemove(context, id, "import")
                return VaultImportResult.Success(entry)
            }
            journalUpsert(
                context,
                VaultJournalEntry(
                    op = "import", entryId = id, tempName = publicName,
                    phase = "pending-delete", originalUri = item.uriString,
                ),
            )
            when (val outcome = deleteOriginal(context, item)) {
                is DeleteOriginalOutcome.Deleted -> {
                    journalRemove(context, id, "import")
                    VaultImportResult.Success(entry)
                }
                is DeleteOriginalOutcome.NeedConsent ->
                    VaultImportResult.NeedDeleteConsent(outcome.sender, id)
                is DeleteOriginalOutcome.Failed -> VaultImportResult.Failure(
                    "文件已经存入隐私空间，但原位置的那份没删掉（${outcome.message}）。" +
                        "请手动删掉原文件，免得外面还能看到",
                )
            }
        } catch (e: Exception) {
            if (!metaSaved) {
                // 清单/记录还没落盘：回滚加密副本，原文件没有动过
                runCatching { writer?.abort() }
                if (!lockedMode) {
                    entriesCache = baseEntries
                    shaCache = baseSha
                    entriesVersion.intValue++
                }
                val gone = deleteBlobEverywhere(context, id)
                journalPurgeIfNeeded(context, id, gone)
                runCatching { journalRemove(context, id, "import") }
                VaultImportResult.Failure("存入失败：${e.message ?: "未知原因"}，原文件没有动")
            } else {
                // 清单已落盘、文件已在隐私空间里，只是删原文件环节出问题：
                // 绝不能回滚加密副本，如实告诉用户原位置还有一份
                VaultImportResult.Failure(
                    "文件已经存入隐私空间，但原位置的那份没删掉（${e.message ?: "未知原因"}）。" +
                        "请手动删掉原文件，免得外面还能看到",
                )
            }
        }
    }

    /** 删原文件：先直接删，系统不让就走系统同意弹窗。 */
    private fun deleteOriginal(context: Context, item: VaultImportItem): DeleteOriginalOutcome {
        val sourceFile = sourceFileOf(item)
        val uri = runCatching { Uri.parse(item.uriString) }.getOrNull()
        if (uri != null && uri.scheme == "content") {
            return deleteContentUri(context, uri)
        }
        if (sourceFile != null) {
            if (!sourceFile.exists()) return DeleteOriginalOutcome.Deleted
            if (sourceFile.delete()) {
                cleanupMediaStoreRow(context, sourceFile.absolutePath)
                return DeleteOriginalOutcome.Deleted
            }
            // 直接删不掉（多半是相册里的文件）：找它在系统媒体库里的记录再删
            val mediaUri = findMediaStoreUri(context, sourceFile.absolutePath)
            if (mediaUri != null) return deleteContentUri(context, mediaUri)
            return DeleteOriginalOutcome.Failed("没有删除权限")
        }
        return DeleteOriginalOutcome.Failed("找不到原文件位置")
    }

    private fun deleteContentUri(context: Context, uri: Uri): DeleteOriginalOutcome {
        return try {
            val rows = context.contentResolver.delete(uri, null, null)
            if (rows > 0) DeleteOriginalOutcome.Deleted
            else DeleteOriginalOutcome.Failed("系统说这个文件不存在或删不掉")
        } catch (e: SecurityException) {
            when {
                Build.VERSION.SDK_INT >= 30 -> runCatching {
                    val pending = MediaStore.createDeleteRequest(
                        context.contentResolver, listOf(uri),
                    )
                    DeleteOriginalOutcome.NeedConsent(pending.intentSender)
                }.getOrDefault(DeleteOriginalOutcome.Failed("系统不让删这个文件"))
                Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException ->
                    DeleteOriginalOutcome.NeedConsent(e.userAction.actionIntent.intentSender)
                else -> DeleteOriginalOutcome.Failed("没有删除权限")
            }
        } catch (e: Exception) {
            DeleteOriginalOutcome.Failed(e.message ?: "删除失败")
        }
    }

    @Suppress("DEPRECATION")
    private fun findMediaStoreUri(context: Context, path: String): Uri? = runCatching {
        val collection = MediaStore.Files.getContentUri("external")
        context.contentResolver.query(
            collection, arrayOf(MediaStore.Files.FileColumns._ID),
            "${MediaStore.Files.FileColumns.DATA} = ?", arrayOf(path), null,
        )?.use { c ->
            if (c.moveToFirst()) {
                Uri.withAppendedPath(collection, c.getLong(0).toString())
            } else null
        }
    }.getOrNull()

    /** 文件已删但媒体库记录还在时清掉记录，免得相册留个打不开的影子。尽力而为。 */
    private fun cleanupMediaStoreRow(context: Context, path: String) {
        runCatching {
            val uri = findMediaStoreUri(context, path) ?: return
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
    }

    /** 不弹窗地试删原文件（恢复流程用），删掉/已不存在返回 true。 */
    private fun tryDeleteOriginalQuiet(context: Context, uriString: String): Boolean {
        val item = VaultImportItem(uriString = uriString, name = "", kind = VaultKind.FILE)
        return deleteOriginal(context, item) is DeleteOriginalOutcome.Deleted
    }

    /** journal 里记的原文件还在不在（查不到就当还在，走正常回滚）。 */
    private fun originalStillExists(context: Context, entryId: String): Boolean {
        val uriString = readJournal(context)
            .firstOrNull { it.entryId == entryId && it.op == "import" }
            ?.originalUri ?: return true
        val item = VaultImportItem(uriString = uriString, name = "", kind = VaultKind.FILE)
        sourceFileOf(item)?.let { return it.exists() }
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return true
        if (uri.scheme != "content") return true
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { it.moveToFirst() } ?: false
        }.getOrDefault(true)
    }

    /**
     * 系统删除同意弹窗的结果。granted=false（用户拒绝）就回滚：
     * 删掉加密副本和清单记录，原文件原样保留，等于没存入过。
     */
    suspend fun confirmDeleteOriginal(
        context: Context, entryId: String, granted: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val ctx = remember(context)
        // 锁着移入的条目：记录在公共文件夹（旧版在私有侧边文件），回滚不用钥匙
        val hasLockedRecord = VaultPublicStore.exists(
            ctx, VaultPublicNames.lockedRecordName(entryId),
        ) || File(lockedEntriesDir(ctx), "$entryId.json").exists()
        if (hasLockedRecord && entriesCache.none { it.id == entryId }) {
            return@withContext runCatching {
                mutex.withLock {
                    if (!granted && originalStillExists(ctx, entryId)) {
                        val gone = deleteBlobEverywhere(ctx, entryId)
                        journalPurgeIfNeeded(ctx, entryId, gone)
                    }
                    journalRemove(ctx, entryId, "import")
                }
                Result.success(Unit)
            }.getOrElse {
                Result.failure(IllegalStateException("处理失败：${it.message ?: "未知原因"}"))
            }
        }
        val key = keyCopy()
            ?: return@withContext Result.failure(IllegalStateException("隐私空间已锁定"))
        try {
            mutex.withLock {
                if (granted) {
                    // 用户同意后系统已经把原文件删了，这里只清记录
                    journalRemove(ctx, entryId, "import")
                    Result.success(Unit)
                } else if (!originalStillExists(ctx, entryId)) {
                    // 结果说没同意、但原文件其实已经被系统删了（结果竞态）：
                    // 加密副本是唯一一份，绝不能回滚，保留条目只清记录
                    journalRemove(ctx, entryId, "import")
                    Result.success(Unit)
                } else {
                    // 先记清理 journal 再改清单：中途被杀也不会把
                    // 已回滚的加密文件当孤儿找回复活
                    journalUpsert(
                        ctx,
                        VaultJournalEntry(
                            op = "purge", entryId = entryId, phase = "pending-purge",
                        ),
                    )
                    entriesCache = entriesCache.filter { it.id != entryId }
                    shaCache = shaCache - entryId
                    saveMeta(ctx, key)
                    val gone = deleteBlobEverywhere(ctx, entryId)
                    journalPurgeIfNeeded(ctx, entryId, gone)
                    journalRemove(ctx, entryId, "import")
                    Result.success(Unit)
                }
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("处理失败：${e.message ?: "未知原因"}"))
        } finally {
            key.fill(0)
        }
    }

    // ---- 移出 / 删除 ----

    /**
     * 移出隐私空间：解密回原位置；原位置写不进去就放到 Download/随播/，
     * 成功信息里会写明放到了哪里。校验通过后才删加密副本。
     */
    suspend fun exportEntry(context: Context, entryId: String): Result<String> =
        withContext(Dispatchers.IO) {
            val ctx = remember(context)
            val key = keyCopy()
                ?: return@withContext Result.failure(IllegalStateException("请先解锁隐私空间"))
            try {
                mutex.withLock {
                    val entry = entriesCache.firstOrNull { it.id == entryId }
                        ?: return@withLock Result.failure(
                            IllegalStateException("找不到这个文件"),
                        )
                    if (!blobExistsAnywhere(ctx, entryId)) {
                        refreshEntryAvailability(ctx)
                        return@withLock Result.failure(
                            IllegalStateException(
                                "这个文件丢失了：下载/随播 里的加密文件不见了，移不出来",
                            ),
                        )
                    }
                    // 先解密到私有临时文件并校验，确认完好再往外放
                    val plainTmp = File(plainTmpDir(ctx), "export-$entryId.tmp")
                    val entryKey = entryKeyCopy(ctx, entry)
                        ?: return@withLock Result.failure(
                            IllegalStateException("解不开这个文件的钥匙，没有移出"),
                        )
                    try {
                        val sha = try {
                            val blobInput = openBlobInput(ctx, entry)
                                ?: throw IOException("加密文件打不开")
                            blobInput.use { input ->
                                FileOutputStream(plainTmp).use { out ->
                                    VaultCrypto.decryptStream(
                                        input, out, entryKey,
                                        entryId.toByteArray(Charsets.UTF_8),
                                    )
                                }
                            }
                        } finally {
                            entryKey.fill(0)
                        }
                        val expected = shaCache[entryId]
                        if (expected != null && expected != sha) {
                            plainTmp.delete()
                            return@withLock Result.failure(
                                IllegalStateException("文件校验没通过，没有移出，隐私空间里的副本还在"),
                            )
                        }
                        val destination = writeExportedFile(ctx, entry, plainTmp)
                        plainTmp.delete()
                        // 先记清理 journal 再改清单，中途被杀也不会复活
                        journalUpsert(
                            ctx,
                            VaultJournalEntry(
                                op = "purge", entryId = entryId, phase = "pending-purge",
                            ),
                        )
                        entriesCache = entriesCache.filter { it.id != entryId }
                        shaCache = shaCache - entryId
                        saveMeta(ctx, key)
                        val gone = deleteBlobEverywhere(ctx, entryId)
                        journalPurgeIfNeeded(ctx, entryId, gone)
                        journalRemove(ctx, entryId, "import")
                        journalRemove(ctx, entryId, "migrate")
                        Result.success(
                            if (gone) destination
                            else destination + "（加密副本没删掉，下次解锁会自动清理）",
                        )
                    } catch (e: Exception) {
                        plainTmp.delete()
                        Result.failure(
                            IllegalStateException("移出失败：${e.message ?: "未知原因"}，文件还在隐私空间里"),
                        )
                    }
                }
            } finally {
                key.fill(0)
            }
        }

    /** 把解密好的文件放到原位置或 Download/随播/，返回给用户看的说明。 */
    private fun writeExportedFile(context: Context, entry: VaultEntry, plain: File): String {
        // 先试原位置
        if (entry.originalPath.isNotBlank()) {
            val original = File(entry.originalPath)
            val parent = original.parentFile
            if (parent != null && parent.exists() && parent.canWrite()) {
                val target = uniqueFile(parent, original.name)
                runCatching {
                    plain.inputStream().use { input ->
                        FileOutputStream(target).use { input.copyTo(it) }
                    }
                    if (target.length() != plain.length()) {
                        target.delete()
                        throw IOException("没写完整")
                    }
                    MediaScannerConnection.scanFile(
                        context, arrayOf(target.absolutePath), null, null,
                    )
                    return "已移出到原来的位置：${target.absolutePath}"
                }
                target.delete()
            }
        }
        // 原位置不行：放 Download/随播/
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, entry.name)
                put(
                    MediaStore.Downloads.MIME_TYPE,
                    entry.mimeType.ifBlank { "application/octet-stream" },
                )
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/随播",
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("保存到下载文件夹失败")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    plain.inputStream().use { it.copyTo(out) }
                } ?: throw IOException("保存到下载文件夹失败")
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            val actualName = runCatching {
                resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: entry.name
            return "原位置放不回去，已移出到 Download/随播/$actualName"
        }
        @Suppress("DEPRECATION")
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "随播",
        )
        if (!dir.exists() && !dir.mkdirs()) throw IOException("建不了 Download/随播 文件夹")
        val target = uniqueFile(dir, entry.name)
        plain.inputStream().use { input ->
            FileOutputStream(target).use { input.copyTo(it) }
        }
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), null, null)
        return "原位置放不回去，已移出到 Download/随播/${target.name}"
    }

    private fun uniqueFile(dir: File, name: String): File {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var candidate = File(dir, name)
        var seq = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($seq)$ext")
            seq++
        }
        return candidate
    }

    /** 在隐私空间里彻底删除（不可恢复）。 */
    suspend fun deleteEntry(context: Context, entryId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val ctx = remember(context)
            val key = keyCopy()
                ?: return@withContext Result.failure(IllegalStateException("请先解锁隐私空间"))
            try {
                mutex.withLock {
                    // 文件已丢失的条目也能删记录；先记清理 journal 防复活
                    journalUpsert(
                        ctx,
                        VaultJournalEntry(
                            op = "purge", entryId = entryId, phase = "pending-purge",
                        ),
                    )
                    entriesCache = entriesCache.filter { it.id != entryId }
                    shaCache = shaCache - entryId
                    saveMeta(ctx, key)
                    val gone = deleteBlobEverywhere(ctx, entryId)
                    journalPurgeIfNeeded(ctx, entryId, gone)
                    File(thumbsDir(ctx), "$entryId.jpg").delete()
                    journalRemove(ctx, entryId, "import")
                    journalRemove(ctx, entryId, "migrate")
                    Result.success(Unit)
                }
            } catch (e: Exception) {
                Result.failure(IllegalStateException("删除失败：${e.message ?: "未知原因"}"))
            } finally {
                key.fill(0)
            }
        }

    // ---- 下载直达隐私空间：待存入队列 ----

    /**
     * 下载完成但隐私空间锁着/没设置时，把成品挪进私有待存入区并记 journal，
     * 下次解锁自动存入。文件全程在 App 私有目录，相册看不到。
     */
    internal fun enqueuePending(
        context: Context, source: File, name: String, kind: VaultKind,
        mimeType: String, width: Int = 0, height: Int = 0,
    ): Boolean {
        val ctx = remember(context)
        return runCatching {
            val id = UUID.randomUUID().toString()
            val dest = File(pendingDir(ctx), "$id.bin")
            if (!source.renameTo(dest)) {
                source.inputStream().use { input ->
                    FileOutputStream(dest).use { input.copyTo(it) }
                }
                if (dest.length() != source.length()) {
                    dest.delete()
                    return false
                }
                source.delete()
            }
            journalUpsert(
                ctx,
                VaultJournalEntry(
                    op = "pending", entryId = id, tempName = dest.name,
                    phase = "pending-import", name = name, kind = kind.name,
                    mimeType = mimeType, sizeBytes = dest.length(),
                    width = width, height = height,
                ),
            )
            true
        }.getOrDefault(false)
    }

    /**
     * 解锁成功后在后台处理下载直达的待存入文件：不管这次解锁是进隐私空间、
     * 还是移入弹窗里解的，都不用再进一次隐私空间才存。已解锁直接存、
     * 锁着待存的逻辑不变（见 DownloadEngine.saveFinished）。
     */
    private fun processPendingImportsAsync(context: Context) {
        // 绝不能让它把「解锁成功」变成失败：出问题就留着待存入，下次解锁再试
        runCatching {
            val ctx = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { processPendingImports(ctx) }
            }
        }
    }

    /** 解锁后把待存入的下载文件逐个加密存入，返回成功个数。 */
    suspend fun processPendingImports(context: Context): Int = withContext(Dispatchers.IO) {
        val ctx = remember(context)
        if (!_unlocked.value) return@withContext 0
        // 解锁触发与进隐私空间页触发可能同时跑：只让一份处理，另一份直接返回，
        // 免得同一个待存入文件被存两遍
        if (!pendingImportMutex.tryLock()) return@withContext 0
        try {
        val pendings = readJournal(ctx).filter { it.op == "pending" }
        var done = 0
        for (pending in pendings) {
            val file = File(pendingDir(ctx), pending.tempName)
            if (!file.exists()) {
                journalRemove(ctx, pending.entryId, "pending")
                continue
            }
            val result = importItem(
                ctx,
                VaultImportItem(
                    uriString = Uri.fromFile(file).toString(),
                    name = pending.name.ifBlank { "下载文件" },
                    kind = runCatching { VaultKind.valueOf(pending.kind) }
                        .getOrDefault(VaultKind.FILE),
                    sizeBytes = file.length(),
                    width = pending.width,
                    height = pending.height,
                    mimeType = pending.mimeType,
                    originalPath = "",
                ),
                deleteOriginal = true,
            )
            if (result is VaultImportResult.Success) {
                journalRemove(ctx, pending.entryId, "pending")
                done++
            }
            // 失败就留着，下次解锁再试，文件不会丢
        }
        done
        } finally {
            pendingImportMutex.unlock()
        }
    }

    // ---- 播放与临时解密 ----

    fun playbackUri(entry: VaultEntry): Uri = Uri.parse("vault://${entry.id}")

    /**
     * 播放器数据源：vault:// 走分块解密（边播边解，明文不落盘，可拖进度），
     * 其他地址交给系统默认数据源。
     */
    fun dataSourceFactory(context: Context): DataSource.Factory {
        val ctx = remember(context)
        val fallback = DefaultDataSource.Factory(ctx)
        return DataSource.Factory {
            VaultRoutingDataSource(ctx, fallback)
        }
    }

    /**
     * 播放数据源打开加密文件：公共文件夹走 MediaStore 定位读，
     * 私有旧副本走文件定位读。失败原因分清：锁定 / 文件丢失。
     */
    internal fun openBlobForPlayback(
        context: Context,
        entryId: String,
    ): Result<Pair<VaultRandomReader, ByteArray>> {
        if (vaultKey == null ||
            (!_unlocked.value && playbackSessions == 0 && !pendingKeyWipe)
        ) {
            return Result.failure(IOException("隐私空间已锁定"))
        }
        val entry = entriesCache.firstOrNull { it.id == entryId }
        if (entry != null && !blobExistsAnywhere(context, entryId)) {
            refreshEntryAvailability(context)
            return Result.failure(
                IOException("这个文件丢失了：下载/随播 里的加密文件不见了"),
            )
        }
        // 给副本：数据源关掉时销毁自己的副本，不影响保险箱钥匙本身
        val key = if (entry != null) {
            entryKeyCopy(context, entry)
                ?: return Result.failure(IOException("隐私空间已锁定"))
        } else {
            vaultKey?.copyOf()
                ?: return Result.failure(IOException("隐私空间已锁定"))
        }
        val reader = if (entry != null) {
            openBlobReader(context, entry)
        } else {
            VaultPublicStore.openRandomReader(
                context, VaultPublicNames.blobName(entryId),
            ) ?: blobFile(context, entryId).takeIf { it.exists() }?.let {
                runCatching { VaultRandomReader.fromFile(it) }.getOrNull()
            }
        }
        if (reader == null) {
            key.fill(0)
            return Result.failure(
                IOException("这个文件丢失了：下载/随播 里的加密文件不见了"),
            )
        }
        return Result.success(reader to key)
    }

    /**
     * 解密到私有临时文件（音乐/图片打开用）。调用方用完删；
     * 锁定隐私空间时也会统一删掉。注意：这段时间明文在私有目录里，
     * 其他 App 读不到，但这是音乐/图片的取舍（视频不走这条路）。
     */
    suspend fun decryptToTempFile(context: Context, entry: VaultEntry): File? =
        withContext(Dispatchers.IO) {
            val ctx = remember(context)
            val key = entryKeyCopy(ctx, entry) ?: return@withContext null
            try {
                val blobInput = openBlobInput(ctx, entry)
                    ?: return@withContext null
                val ext = entry.name.substringAfterLast('.', "")
                    .takeIf { it.length in 1..8 && it.all { c -> c.isLetterOrDigit() } }
                val out = File(
                    plainTmpDir(ctx),
                    "plain-${entry.id}" + if (ext != null) ".$ext" else "",
                )
                blobInput.use { input ->
                    FileOutputStream(out).use { output ->
                        VaultCrypto.decryptStream(
                            input, output, key, entry.id.toByteArray(Charsets.UTF_8),
                        )
                    }
                }
                out
            } catch (e: Exception) {
                null
            } finally {
                key.fill(0)
            }
        }

    /** 删掉明文临时文件和封面缓存（锁定时自动调用）。 */
    fun clearTempFiles(context: Context) {
        val ctx = remember(context)
        runCatching { plainTmpDir(ctx).listFiles()?.forEach { it.deleteRecursively() } }
        runCatching { thumbsDir(ctx).listFiles()?.forEach { it.deleteRecursively() } }
    }

    internal fun thumbFile(context: Context, entryId: String): File =
        File(thumbsDir(context), "$entryId.jpg")

    /**
     * 解锁后生成真封面：视频随机解密取一帧（大文件也不整份解密），
     * 图片解密到内存降采样。只进内存缓存，上锁清除，明文不落盘。
     */
    /** 拖进度预览：随机解密取指定时间点一帧，明文只在内存。 */
    suspend fun frameBitmap(
        context: Context,
        entryId: String,
        timeMs: Long,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val ctx = remember(context)
        if (!_unlocked.value && playbackSessions == 0) return@withContext null
        val entry = entriesCache.firstOrNull { it.id == entryId }
            ?: return@withContext null
        if (entry.kind != VaultKind.VIDEO) return@withContext null
        val key = entryKeyCopy(ctx, entry) ?: return@withContext null
        try {
            val reader = openBlobReader(ctx, entry)
                ?: return@withContext null
            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(
                        VaultMediaDataSource(reader, key, entry.id),
                    )
                    // 同 Player 预览：最近关键帧 + 小尺寸，快
                    val frame = if (android.os.Build.VERSION.SDK_INT >= 27) {
                        retriever.getScaledFrameAtTime(
                            timeMs.coerceAtLeast(0) * 1000,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            240, 240,
                        )
                    } else {
                        retriever.getFrameAtTime(
                            timeMs.coerceAtLeast(0) * 1000,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        )
                    }
                    frame?.let { scaleCoverDown(it, 240) }
                } finally {
                    retriever.release()
                }
            }.getOrNull()
        } finally {
            key.fill(0)
        }
    }

    /**
     * 拖进度缩略图条：随机解密逐张取帧，取帧器和钥匙只开一次。
     * 明文只在内存，绝不落盘；上锁（且不在播放）时立刻停。
     * [onFrame] 返回 false 时停（连续失败太多/已切走）。
     */
    suspend fun forEachFrameBitmap(
        context: Context,
        entryId: String,
        timesMs: List<Long>,
        indices: List<Int>,
        onFrame: suspend (index: Int, bitmap: Bitmap?) -> Boolean,
    ) {
        withContext(Dispatchers.IO) {
            val ctx = remember(context)
            if (!_unlocked.value && playbackSessions == 0) return@withContext
            val entry = entriesCache.firstOrNull { it.id == entryId }
                ?: return@withContext
            if (entry.kind != VaultKind.VIDEO) return@withContext
            val key = entryKeyCopy(ctx, entry) ?: return@withContext
            try {
                val reader = openBlobReader(ctx, entry)
                    ?: return@withContext
                val retriever = MediaMetadataRetriever()
                try {
                    val opened = runCatching {
                        retriever.setDataSource(
                            VaultMediaDataSource(reader, key, entry.id),
                        )
                    }.isSuccess
                    if (!opened) return@withContext
                    for (index in indices) {
                        currentCoroutineContext().ensureActive()
                        // 生成途中上锁就停，不继续解密
                        if (!_unlocked.value && playbackSessions == 0) break
                        val bitmap = retrieverFrameAt(
                            retriever, timesMs[index], SEEK_STRIP_THUMB_PX,
                        )?.let { toSeekStripBitmap(it) }
                        if (!onFrame(index, bitmap)) break
                    }
                } finally {
                    runCatching { retriever.release() }
                }
            } finally {
                key.fill(0)
            }
        }
    }

    suspend fun coverBitmap(context: Context, entry: VaultEntry): Bitmap? =
        withContext(Dispatchers.IO) {
            val ctx = remember(context)
            if (!_unlocked.value) return@withContext null
            coverCache.get(entry.id)?.let { return@withContext it }
            val key = entryKeyCopy(ctx, entry) ?: return@withContext null
            try {
                if (!blobExistsAnywhere(ctx, entry.id)) return@withContext null
                val bitmap = runCatching {
                    when (entry.kind) {
                        VaultKind.VIDEO -> {
                            val reader = openBlobReader(ctx, entry)
                                ?: return@runCatching null
                            val retriever = MediaMetadataRetriever()
                            try {
                                retriever.setDataSource(
                                    VaultMediaDataSource(reader, key, entry.id),
                                )
                                extractNonBlackFrame(retriever, entry.durationMs)
                                    ?.let { scaleCoverDown(it, 384) }
                            } finally {
                                retriever.release()
                            }
                        }
                        VaultKind.IMAGE -> {
                            if (entry.sizeBytes > 32L * 1024 * 1024) {
                                null
                            } else {
                                val out = java.io.ByteArrayOutputStream()
                                val blobInput = openBlobInput(ctx, entry)
                                    ?: return@runCatching null
                                blobInput.use { input ->
                                    VaultCrypto.decryptStream(
                                        input, out, key,
                                        entry.id.toByteArray(Charsets.UTF_8),
                                    )
                                }
                                val bytes = out.toByteArray()
                                val bounds = BitmapFactory.Options().apply {
                                    inJustDecodeBounds = true
                                }
                                BitmapFactory.decodeByteArray(
                                    bytes, 0, bytes.size, bounds,
                                )
                                var sample = 1
                                while (bounds.outWidth / (sample * 2) >= 320 &&
                                    bounds.outHeight / (sample * 2) >= 320
                                ) {
                                    sample *= 2
                                }
                                BitmapFactory.decodeByteArray(
                                    bytes, 0, bytes.size,
                                    BitmapFactory.Options().apply {
                                        inSampleSize = sample
                                    },
                                )
                            }
                        }
                        else -> null
                    }
                }.getOrNull()
                if (bitmap != null && _unlocked.value) {
                    coverCache.put(entry.id, bitmap)
                }
                bitmap
            } finally {
                key.fill(0)
            }
        }
}

/**
 * 给取帧用的随机解密数据源：按块解密，明文只在内存里。
 * 加密文件在公共文件夹时 reader 是 MediaStore 定位读通道。
 */
private class VaultMediaDataSource(
    private val reader: VaultRandomReader,
    private val key: ByteArray,
    entryId: String,
) : MediaDataSource() {
    private val aad = entryId.toByteArray(Charsets.UTF_8)
    private val baseIv: ByteArray
    private val plainSize: Long
    private var cachedIndex = -1L
    private var cachedChunk: ByteArray = ByteArray(0)

    init {
        val header = ByteArray(VaultCrypto.HEADER_BYTES)
        reader.readFullyAt(0, header)
        val parsed = VaultCrypto.parseHeader(header)
        baseIv = parsed.first
        plainSize = parsed.second
    }

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= plainSize) return -1
        var done = 0
        while (done < size && position + done < plainSize) {
            val pos = position + done
            val index = pos / VaultCrypto.CHUNK_BYTES
            if (index != cachedIndex) {
                val frameLen = VaultCrypto.chunkPlainLength(plainSize, index) +
                    VaultCrypto.TAG_BYTES
                val frame = ByteArray(frameLen)
                reader.readFullyAt(VaultCrypto.frameOffset(index), frame)
                cachedChunk = VaultCrypto.decryptChunk(frame, key, baseIv, index, aad)
                cachedIndex = index
            }
            val inChunk = (pos % VaultCrypto.CHUNK_BYTES).toInt()
            val count = minOf(
                size - done, cachedChunk.size - inChunk,
                (plainSize - pos).toInt(),
            )
            System.arraycopy(cachedChunk, inChunk, buffer, offset + done, count)
            done += count
        }
        return done
    }

    override fun getSize(): Long = plainSize

    override fun close() {
        runCatching { reader.close() }
        key.fill(0)
    }
}

/** 把 vault:// 和普通地址分流的数据源。 */
private class VaultRoutingDataSource(
    private val context: Context,
    private val fallbackFactory: DefaultDataSource.Factory,
) : DataSource {
    private var delegate: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        delegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = if (dataSpec.uri.scheme == "vault") {
            VaultDataSource(context)
        } else {
            fallbackFactory.createDataSource()
        }
        delegate = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = delegate?.uri

    override fun close() {
        delegate?.close()
        delegate = null
    }
}

/**
 * 分块解密数据源：播放器要哪一段就解哪一块（256KB），
 * 明文只在内存里，不写盘。锁定后（播放结束时）钥匙销毁，后续读取失败。
 */
private class VaultDataSource(private val context: Context) : DataSource {
    private var reader: VaultRandomReader? = null
    private var uri: Uri? = null
    private var entryId: String = ""
    private var key: ByteArray? = null
    private var baseIv: ByteArray = ByteArray(12)
    private var plainSize: Long = 0
    private var position: Long = 0
    private var remaining: Long = 0
    private var chunkIndex: Long = -1
    private var chunkPlain: ByteArray = ByteArray(0)
    private var counted = false

    override fun addTransferListener(transferListener: TransferListener) = Unit

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        entryId = dataSpec.uri.host ?: dataSpec.uri.path?.trim('/') ?: ""
        val (blobReader, vaultKey) = Vault.openBlobForPlayback(context, entryId)
            .getOrElse { throw IOException(it.message ?: "隐私空间已锁定") }
        key = vaultKey
        reader = blobReader
        val header = ByteArray(VaultCrypto.HEADER_BYTES)
        blobReader.readFullyAt(0, header)
        val (iv, size) = VaultCrypto.parseHeader(header)
        baseIv = iv
        plainSize = size
        position = dataSpec.position
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            (plainSize - position).coerceAtLeast(0)
        } else {
            dataSpec.length
        }
        Vault.onDataSourceOpened()
        counted = true
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining <= 0L || position >= plainSize) return C.RESULT_END_OF_INPUT
        val index = position / VaultCrypto.CHUNK_BYTES
        if (index != chunkIndex) {
            val blobReader = reader ?: throw IOException("隐私空间已锁定")
            val frameLen = VaultCrypto.chunkPlainLength(plainSize, index) + VaultCrypto.TAG_BYTES
            val frame = ByteArray(frameLen)
            blobReader.readFullyAt(VaultCrypto.frameOffset(index), frame)
            val k = key ?: throw IOException("隐私空间已锁定")
            // 钥匙被销毁（全 0）时解密会失败，正是我们想要的
            chunkPlain = VaultCrypto.decryptChunk(
                frame, k, baseIv, index, entryId.toByteArray(Charsets.UTF_8),
            )
            chunkIndex = index
        }
        val inChunk = (position - index * VaultCrypto.CHUNK_BYTES).toInt()
        val count = minOf(
            length.toLong(), remaining, (chunkPlain.size - inChunk).toLong(),
        ).toInt()
        if (count <= 0) return C.RESULT_END_OF_INPUT
        System.arraycopy(chunkPlain, inChunk, buffer, offset, count)
        position += count
        remaining -= count
        return count
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        runCatching { reader?.close() }
        reader = null
        chunkPlain = ByteArray(0)
        key?.fill(0)
        key = null
        if (counted) {
            counted = false
            Vault.onDataSourceClosed()
        }
    }
}

// ---------------------------------------------------------------------------
// 界面：VaultTab（设置密码 / 锁定 / 列表）+ VaultImportDialog（移入）
// ---------------------------------------------------------------------------

private fun vaultKindLabel(kind: VaultKind): String = when (kind) {
    VaultKind.VIDEO -> "视频"
    VaultKind.MUSIC -> "音乐"
    VaultKind.IMAGE -> "图片"
    VaultKind.FILE -> "其他"
}

private fun vaultKindIcon(kind: VaultKind) = when (kind) {
    VaultKind.VIDEO -> AppIcons.Play
    VaultKind.MUSIC -> AppIcons.MusicNote
    VaultKind.IMAGE -> AppIcons.ImageIcon
    VaultKind.FILE -> AppIcons.FileIcon
}

private fun demoVaultEntries(): List<VaultEntry> = listOf(
    VaultEntry(
        id = "demo-v1", name = "海边旅行记录_2026年跨年.mp4", kind = VaultKind.VIDEO,
        sizeBytes = 1_258_291_200, durationMs = 2_430_000, width = 3840, height = 2160,
        mimeType = "video/mp4", addedAt = 1_767_000_000_000,
        progressPositionMs = 754_000, progressDurationMs = 2_430_000,
        progressUpdatedAt = 1_767_000_000_000,
    ),
    VaultEntry(
        id = "demo-v2", name = "生日聚会全程录像（大家都在）.mp4", kind = VaultKind.VIDEO,
        sizeBytes = 402_653_184, durationMs = 754_000, width = 1920, height = 1080,
        mimeType = "video/mp4", addedAt = 1_766_996_400_000,
    ),
    VaultEntry(
        id = "demo-m1", name = "演唱会现场录音.flac", kind = VaultKind.MUSIC,
        sizeBytes = 188_743_680, durationMs = 412_000,
        mimeType = "audio/flac", addedAt = 1_766_992_800_000,
    ),
    VaultEntry(
        id = "demo-i1", name = "全家福合影.jpg", kind = VaultKind.IMAGE,
        sizeBytes = 8_388_608, width = 6000, height = 4000,
        mimeType = "image/jpeg", addedAt = 1_766_989_200_000,
    ),
    VaultEntry(
        id = "demo-f1", name = "重要证件扫描件.pdf", kind = VaultKind.FILE,
        sizeBytes = 3_145_728, mimeType = "application/pdf", addedAt = 1_766_985_600_000,
    ),
)

@Composable
private fun VaultPinField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { c -> c.isDigit() }.take(12)) },
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun VaultHeader(title: String, subtitle: String) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(72.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    AppIcons.Shield, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(36.dp),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 首次设置密码：输两次 + 忘记找不回来的警告。demo 时只展示不做事。 */
@Composable
private fun VaultSetupContent(
    demo: Boolean,
    onSetupDone: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        VaultHeader(
            "设置隐私空间密码",
            "存进隐私空间的文件会被加密，放在下载/随播 文件夹里（文件名是随机编号，" +
                "看不出原标题），原位置和相册里看不到，只能在这里打开。" +
                "卸载重装后输这个密码就能认领回来。",
        )
        Spacer(Modifier.height(20.dp))
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    AppIcons.Lock, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "忘记密码，里面的文件就找不回来了，没有任何办法恢复。请记牢，" +
                        "密码设长一点更安全。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        VaultPinField(pin, { pin = it }, "设置密码（4-12 位数字）", enabled = !busy)
        Spacer(Modifier.height(12.dp))
        VaultPinField(confirm, { confirm = it }, "再输一次确认", enabled = !busy)
        if (error.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(error, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                if (demo) return@Button
                when {
                    pin.length < 4 -> error = "密码至少 4 位数字"
                    pin != confirm -> error = "两次输入的密码不一样"
                    else -> {
                        busy = true
                        error = ""
                        scope.launch {
                            val result = Vault.setup(context, pin)
                            busy = false
                            result.onSuccess { onSetupDone() }
                                .onFailure { error = it.message ?: "设置失败" }
                        }
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text("设置密码")
        }
    }
}

/**
 * 放弃隐私空间入口（忘记密码/旧数据解不开时的出路）：二次确认后
 * 删掉下载/随播 里的全部加密文件和本机配置，之后可重新设置。
 */
@Composable
private fun VaultAbandonSection(onAbandoned: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showConfirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    TextButton(
        onClick = { showConfirm = true },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("忘记密码？放弃隐私空间并删除全部加密文件")
    }
    if (error.isNotBlank()) {
        Text(error, color = MaterialTheme.colorScheme.error)
    }
    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { if (!busy) showConfirm = false },
            icon = { Icon(AppIcons.Trash, contentDescription = null) },
            title = { Text("放弃隐私空间？") },
            text = {
                Text(
                    "下载/随播 里的全部加密文件和隐私空间记录都会删掉，" +
                        "里面的文件找不回来。删完可以重新设置密码。",
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        error = ""
                        scope.launch {
                            val result = Vault.abandonVault(context)
                            busy = false
                            result.onSuccess {
                                showConfirm = false
                                onAbandoned()
                            }.onFailure {
                                error = it.message ?: "删除失败"
                                showConfirm = false
                            }
                        }
                    },
                ) { Text("全部删除") }
            },
            dismissButton = {
                TextButton(
                    enabled = !busy,
                    onClick = { showConfirm = false },
                ) { Text("取消") }
            },
        )
    }
}

/**
 * 认领页：下载/随播 里有以前的隐私空间（卸载重装/清数据后），
 * 输原来的密码认领回来。指纹解锁绑旧安装已失效，认领后可重新开启。
 */
@Composable
private fun VaultClaimContent(
    onClaimed: (String) -> Unit,
    onAbandoned: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        VaultHeader(
            "认领以前的隐私空间",
            "下载/随播 文件夹里有以前的隐私空间加密文件。" +
                "输原来的密码就能认领回来，文件和记录都在。" +
                "指纹解锁需要认领后重新开启。",
        )
        Spacer(Modifier.height(20.dp))
        VaultPinField(pin, { pin = it }, "原来的密码", enabled = !busy)
        if (error.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(error, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                if (pin.isEmpty()) {
                    error = "请先输入原来的密码"
                    return@Button
                }
                busy = true
                error = ""
                scope.launch {
                    val result = Vault.claimWithPin(context, pin)
                    busy = false
                    result.onSuccess { message ->
                        pin = ""
                        onClaimed(message)
                    }.onFailure { error = it.message ?: "认领失败" }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text("认领回来")
        }
        Spacer(Modifier.height(12.dp))
        VaultAbandonSection(onAbandoned)
    }
}

/** 只有加密文件、清单不见了：解不开，只能放弃删除后重新设置。 */
@Composable
private fun VaultOrphanBlobsContent(onAbandoned: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        VaultHeader(
            "以前的加密文件解不开",
            "下载/随播 文件夹里有以前的隐私空间加密文件，但清单文件不见了，" +
                "没有清单就解不开这些文件。只能放弃删除它们，再重新设置隐私空间。",
        )
        Spacer(Modifier.height(20.dp))
        VaultAbandonSection(onAbandoned)
    }
}

/** 设置成功后问要不要开指纹解锁。 */
@Composable
private fun VaultBiometricOfferContent(
    onExpectExternalUi: (Boolean) -> Unit,
    notice: String = "",
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        VaultHeader(
            if (notice.isBlank()) "密码设置好了" else notice,
            "要不要开启指纹解锁？以后打开隐私空间不用输密码，密码仍然保留。",
        )
        if (message.isNotBlank()) {
            Spacer(Modifier.height(16.dp))
            Text(message, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = {
                Vault.enrollDoneCallback = { ok ->
                    onExpectExternalUi(false)
                    if (ok) onDone() else message = "没能开启指纹解锁，可以之后在隐私空间里再开"
                }
                onExpectExternalUi(true)
                if (!Vault.enrollBiometric(context)) {
                    onExpectExternalUi(false)
                    message = "这台手机没法用指纹解锁，或还没录指纹"
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(AppIcons.Shield, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("开启指纹解锁")
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text("以后再说")
        }
    }
}

/**
 * 弹指纹解锁框（锁定页、移入弹窗共用）。只能由用户主动进入隐私空间、
 * 点解锁按钮，或主动移入时调用；离开页面/上锁会通过 Vault 统一取消。
 * onError(null) = 用户取消或点了「用密码」，界面改显示密码输入即可；
 * onError(文案) = 真失败，显示文案并改用密码。返回 true 表示框已弹出。
 */
private fun launchVaultBiometricUnlock(
    context: Context,
    onExpectExternalUi: (Boolean) -> Unit,
    onSuccess: () -> Unit,
    onError: (String?) -> Unit,
): Boolean {
    val activity = context as? FragmentActivity ?: run {
        onError("现在没法用指纹解锁，请输密码")
        return false
    }
    val cipher = Vault.biometricCipher(context) ?: run {
        onError("指纹解锁已失效（可能新录了指纹），请先输密码，进去后重新开启")
        return false
    }
    onExpectExternalUi(true)
    var finished = false
    val promptRef = arrayOfNulls<BiometricPrompt>(1)
    fun finish(block: () -> Unit) {
        if (finished) return
        finished = true
        promptRef[0]?.let { Vault.unregisterBiometricPrompt(it) }
        onExpectExternalUi(false)
        block()
    }
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(
                result: BiometricPrompt.AuthenticationResult,
            ) {
                finish {
                    val authorized = result.cryptoObject?.cipher
                    if (authorized != null && Vault.completeBiometricUnlock(authorized)) {
                        onSuccess()
                    } else {
                        onError("指纹解锁失败，请输密码")
                    }
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                finish {
                    if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    ) {
                        onError(null)
                    } else {
                        onError("指纹解锁失败，请输密码")
                    }
                }
            }
            // 指纹没认出来（onAuthenticationFailed）系统框还开着，不处理
        },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("打开隐私空间")
        .setSubtitle("验证指纹")
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        .setNegativeButtonText("用密码")
        .build()
    promptRef[0] = prompt
    Vault.registerBiometricPrompt(prompt)
    return runCatching {
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        true
    }.getOrElse {
        finish { onError("现在没法用指纹解锁，请输密码") }
        false
    }
}

/**
 * 锁定页：只有用户主动点「隐私空间」分类（autoUnlockRequest 变化）或点解锁按钮
 * 才弹指纹。离开动画中的旧页面 active=false，绝不新弹，并取消正在弹的框；
 * 手动上锁/切后台上锁本身也不弹。
 */
@Composable
private fun VaultLockedContent(
    demo: Boolean,
    active: Boolean = true,
    autoUnlockRequest: Int = 0,
    handledAutoUnlockRequest: Int = 0,
    onAutoUnlockHandled: (Int) -> Unit = {},
    onExpectExternalUi: (Boolean) -> Unit,
    onAbandoned: () -> Unit = {},
    onUnlocked: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var lockoutSec by remember { mutableStateOf(0L) }
    val biometricReady = demo || Vault.biometricAvailable(context)
    // 已开指纹时密码先藏起来：进页面直接弹指纹，取消/失败/点「用密码」才露出来
    var showPin by remember { mutableStateOf(demo || !biometricReady) }
    var biometricShowing by remember { mutableStateOf(false) }
    val pinVisible = showPin || !biometricReady

    LaunchedEffect(Unit) {
        if (!demo) {
            while (true) {
                lockoutSec = (Vault.lockoutRemainingMs() + 999) / 1000
                delay(500)
            }
        }
    }

    fun tryUnlock() {
        if (demo || busy) return
        if (pin.isEmpty()) {
            error = "请先输入密码"
            return
        }
        busy = true
        error = ""
        scope.launch {
            val result = Vault.unlockWithPin(context, pin)
            busy = false
            result.onSuccess {
                pin = ""
                onUnlocked()
            }.onFailure { error = it.message ?: "解锁失败" }
        }
    }

    fun tryBiometric() {
        if (demo || !active || biometricShowing) return
        biometricShowing = true
        launchVaultBiometricUnlock(
            context = context,
            onExpectExternalUi = onExpectExternalUi,
            onSuccess = {
                biometricShowing = false
                onUnlocked()
            },
            onError = { message ->
                biometricShowing = false
                // 取消/失败都改输密码，不再自动重弹（想再试点指纹按钮）
                showPin = true
                if (message != null) error = message
            },
        )
    }

    // 主动点隐私空间分类时弹一次；同一个请求处理过就不再弹。
    // 这样手动上锁、切后台回来、离开动画里重组出锁定页都不会乱弹。
    LaunchedEffect(active, autoUnlockRequest, biometricReady) {
        if (!demo && active && autoUnlockRequest > 0 &&
            autoUnlockRequest != handledAutoUnlockRequest
        ) {
            onAutoUnlockHandled(autoUnlockRequest)
            if (biometricReady) tryBiometric()
        }
    }

    // 页面失活（切分类/切标签/返回）或被移出组合时，取消正在弹的指纹框。
    LaunchedEffect(active) {
        if (!active) {
            Vault.cancelBiometricPrompt()
            biometricShowing = false
        }
    }
    DisposableEffect(Unit) {
        onDispose { Vault.cancelBiometricPrompt() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        VaultHeader(
            "隐私空间已锁定",
            when {
                biometricReady && !pinVisible -> "验证指纹打开，或改用密码。"
                biometricReady -> "输入密码，或用指纹打开。"
                else -> "输入密码打开。"
            },
        )
        Spacer(Modifier.height(24.dp))
        if (pinVisible) {
            VaultPinField(pin, { pin = it }, "密码", enabled = !busy && lockoutSec <= 0)
            if (lockoutSec > 0) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "输错太多次了，请等 $lockoutSec 秒再试",
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (error.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(error, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = { tryUnlock() },
                enabled = !busy && lockoutSec <= 0,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Icon(AppIcons.Unlock, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("解锁")
            }
            if (biometricReady) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { tryBiometric() },
                    enabled = !biometricShowing,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(AppIcons.Shield, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("指纹解锁")
                }
            }
        } else {
            if (error.isNotBlank()) {
                Text(error, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(16.dp))
            }
            Button(
                onClick = { tryBiometric() },
                enabled = !biometricShowing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(AppIcons.Shield, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("指纹解锁")
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = { showPin = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("用密码解锁")
            }
        }
        if (!demo) {
            Spacer(Modifier.height(24.dp))
            VaultAbandonSection(onAbandoned)
        }
    }
}

/** 封面：解锁后内存里生成真封面（上锁清除，明文不落盘）；其余用图标。 */
@Composable
private fun VaultCover(entry: VaultEntry, demo: Boolean, coverMode: CoverMode = CoverMode.NORMAL) {
    val context = LocalContext.current
    var bitmap by remember(entry.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(entry.id, entry.missing, demo, coverMode) {
        if (demo || entry.missing || coverMode == CoverMode.HIDDEN) {
            bitmap = null
            return@LaunchedEffect
        }
        if (entry.kind != VaultKind.IMAGE && entry.kind != VaultKind.VIDEO) {
            return@LaunchedEffect
        }
        val raw = Vault.coverBitmap(context, entry)
        // 与列表/继续观看一致：模糊设置下空间封面也用同一档模糊
        bitmap = if (raw != null && coverMode == CoverMode.BLUR) {
            makeBlurredCover(raw, 320)
        } else {
            raw
        }
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier
            .width(72.dp)
            .aspectRatio(4f / 3f),
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    vaultKindIcon(entry.kind), contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

private fun decodeDownsampled(file: File, maxSize: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxSize && bounds.outHeight / (sample * 2) >= maxSize) {
        sample *= 2
    }
    return BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply { inSampleSize = sample },
    )
}

@Composable
fun VaultTab(
    store: Store,
    demo: Boolean,
    active: Boolean = true,
    autoUnlockRequest: Int = 0,
    handledAutoUnlockRequest: Int = 0,
    onAutoUnlockHandled: (Int) -> Unit = {},
    onPlayVideo: (VaultEntry) -> Unit,
    onPlayMusic: (VaultEntry) -> Unit,
    onExpectExternalUi: (Boolean) -> Unit,
) {
    if (demo) {
        when (VaultDemoState.state) {
            "locked" -> VaultLockedContent(
                demo = true, active = false,
                onExpectExternalUi = onExpectExternalUi, onUnlocked = {},
            )
            "setup" -> VaultSetupContent(demo = true, onSetupDone = {})
            else -> VaultListContent(
                entries = demoVaultEntries(), demo = true,
                onPlayVideo = onPlayVideo, onPlayMusic = onPlayMusic,
                onExpectExternalUi = onExpectExternalUi,
            )
        }
        return
    }

    // 离开隐私空间就锁定；去播放不算离开，返回列表仍保持解锁，
    // 只有离开分类、切后台、手动点锁才上锁
    DisposableEffect(Unit) {
        onDispose { if (!Vault.isPlaybackActive()) Vault.lock() }
    }

    val context = LocalContext.current
    val unlocked by Vault.unlocked
    var refresh by remember { mutableIntStateOf(0) }
    var justSetup by remember { mutableStateOf(false) }
    var claimNotice by remember { mutableStateOf("") }
    val isSetup = remember(refresh, unlocked) { Vault.isSetup(context) }
    // 没设置时先看看下载/随播 里有没有以前的隐私空间可认领
    var claimDecision by remember { mutableStateOf<VaultClaimDecision?>(null) }
    LaunchedEffect(refresh, isSetup) {
        claimDecision = if (isSetup) {
            null
        } else {
            withContext(Dispatchers.IO) { Vault.publicClaimDecision(context) }
        }
    }

    // 已解锁/还没设置时，主动进入的自动指纹请求直接作废，
    // 免得之后手动上锁时拿旧请求又弹一次。
    LaunchedEffect(active, autoUnlockRequest, unlocked, isSetup) {
        if (active && autoUnlockRequest > 0 &&
            autoUnlockRequest != handledAutoUnlockRequest && (unlocked || !isSetup)
        ) {
            onAutoUnlockHandled(autoUnlockRequest)
        }
    }

    // 解锁后把下载直达的待存入文件自动存进来；旧版普通记录里的隐私进度
    // 迁进加密清单后删掉明文标题记录。
    LaunchedEffect(unlocked) {
        if (unlocked) {
            val legacy = store.vaultProgressRecords()
            if (legacy.isNotEmpty() && Vault.importLegacyProgress(context, legacy)) {
                store.removeProgressRecords(legacy.map { it.item.id }.toSet())
            }
            withContext(Dispatchers.IO) { Vault.processPendingImports(context) }
        }
    }

    when {
        !isSetup && claimDecision == VaultClaimDecision.CLAIMABLE ->
            VaultClaimContent(
                onClaimed = { message ->
                    claimNotice = message
                    justSetup = true
                    refresh++
                },
                onAbandoned = { refresh++ },
            )
        !isSetup && claimDecision == VaultClaimDecision.ORPHAN_BLOBS_ONLY ->
            VaultOrphanBlobsContent(onAbandoned = { refresh++ })
        !isSetup -> VaultSetupContent(demo = false) {
            claimNotice = ""
            justSetup = true
            refresh++
        }
        justSetup && unlocked -> VaultBiometricOfferContent(
            onExpectExternalUi, notice = claimNotice,
        ) {
            justSetup = false
            claimNotice = ""
        }
        !unlocked -> VaultLockedContent(
            demo = false,
            active = active,
            autoUnlockRequest = autoUnlockRequest,
            handledAutoUnlockRequest = handledAutoUnlockRequest,
            onAutoUnlockHandled = onAutoUnlockHandled,
            onExpectExternalUi = onExpectExternalUi,
            onAbandoned = { refresh++ },
        ) { refresh++ }
        else -> {
            // entriesVersion 变化（存入/移出/删除）时重读列表
            val version = Vault.entriesVersion.intValue
            val entries = remember(version, unlocked) { Vault.entries() }
            VaultListContent(
                entries = entries, demo = false,
                coverMode = store.settings.coverMode,
                onPlayVideo = onPlayVideo, onPlayMusic = onPlayMusic,
                onExpectExternalUi = onExpectExternalUi,
            )
        }
    }
}

@Composable
private fun VaultListContent(
    entries: List<VaultEntry>,
    demo: Boolean,
    coverMode: CoverMode = CoverMode.NORMAL,
    onPlayVideo: (VaultEntry) -> Unit,
    onPlayMusic: (VaultEntry) -> Unit,
    onExpectExternalUi: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf<VaultKind?>(null) }
    var message by remember { mutableStateOf("") }
    var busyId by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<VaultEntry?>(null) }
    var detailTarget by remember { mutableStateOf<VaultEntry?>(null) }
    var imageTarget by remember { mutableStateOf<VaultEntry?>(null) }
    var showChangePin by remember { mutableStateOf(false) }
    var headerMenu by remember { mutableStateOf(false) }

    val counts = VaultKind.entries.associateWith { kind -> entries.count { it.kind == kind } }
    val visible = if (filter == null) entries else entries.filter { it.kind == filter }
    val migration = if (demo) Vault.MigrationUiState() else Vault.migrationState.value
    val bundleError = if (demo) "" else Vault.publicBundleError.value

    // 进列表时核对一遍加密文件还在不在（外部删了要如实标丢失），
    // 旧文件没搬完的顺手续搬
    LaunchedEffect(demo) {
        if (!demo) {
            withContext(Dispatchers.IO) {
                Vault.refreshEntryAvailability(context)
                Vault.scheduleMigration(context)
            }
        }
    }

    fun export(entry: VaultEntry) {
        if (demo || busyId != null) return
        busyId = entry.id
        message = ""
        scope.launch {
            val result = Vault.exportEntry(context, entry.id)
            busyId = null
            message = result.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "移出失败" },
            )
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
        ) {
            Icon(
                AppIcons.Shield, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(8.dp))
            Text("隐私空间", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { if (!demo) Vault.lock() }) {
                Icon(AppIcons.Lock, contentDescription = "锁定")
            }
            Box {
                IconButton(onClick = { headerMenu = true }) {
                    Icon(AppIcons.MoreVert, contentDescription = "更多")
                }
                DropdownMenu(expanded = headerMenu, onDismissRequest = { headerMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("修改密码") },
                        onClick = {
                            headerMenu = false
                            if (!demo) showChangePin = true
                        },
                    )
                    val bioReady = !demo && Vault.biometricAvailable(context)
                    DropdownMenuItem(
                        text = { Text(if (bioReady) "指纹解锁已开启" else "开启指纹解锁") },
                        enabled = !bioReady,
                        onClick = {
                            headerMenu = false
                            if (!demo) {
                                Vault.enrollDoneCallback = { ok ->
                                    onExpectExternalUi(false)
                                    message = if (ok) "指纹解锁已开启"
                                    else "没能开启指纹解锁"
                                }
                                onExpectExternalUi(true)
                                if (!Vault.enrollBiometric(context)) {
                                    onExpectExternalUi(false)
                                    message = "这台手机没法用指纹解锁，或还没录指纹"
                                }
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("锁定隐私空间") },
                        onClick = {
                            headerMenu = false
                            if (!demo) Vault.lock()
                        },
                    )
                }
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            item {
                AppChip(
                    selected = filter == null,
                    onClick = { filter = null },
                    label = "全部 ${entries.size}",
                )
            }
            items(VaultKind.entries) { kind ->
                AppChip(
                    selected = filter == kind,
                    onClick = { filter = kind },
                    label = "${vaultKindLabel(kind)} ${counts[kind] ?: 0}",
                )
            }
        }

        if (migration.running || migration.error.isNotBlank() ||
            bundleError.isNotBlank()
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (migration.error.isNotBlank() || bundleError.isNotBlank()) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Row(
                    Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (migration.running) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(
                        when {
                            migration.running ->
                                "正在把隐私文件搬到下载/随播（${migration.done}/${migration.total}），" +
                                    "搬完前别卸载随播，文件照常能打开"
                            migration.error.isNotBlank() -> migration.error
                            else -> bundleError
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (!migration.running &&
                        (migration.error.isNotBlank() || bundleError.isNotBlank())
                    ) {
                        TextButton(onClick = { Vault.scheduleMigration(context) }) {
                            Text("重试")
                        }
                    }
                }
            }
        }

        if (message.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Row(
                    Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { message = "" }) {
                        Icon(AppIcons.Close, contentDescription = "关闭提示")
                    }
                }
            }
        }

        if (visible.isEmpty()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    AppIcons.EyeOff, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(48.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    if (entries.isEmpty()) "这里还是空的" else "这一类还没有文件",
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "在视频、音乐或文件上选择「存入隐私空间」，文件就会加密存到下载/随播，" +
                        "外面看不到内容，只能在这里打开。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(visible, key = { it.id }) { entry ->
                    var menu by remember(entry.id) { mutableStateOf(false) }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (entry.missing) {
                                    message = "「${entry.name}」文件丢失了：" +
                                        "下载/随播 里的加密文件不见了，打不开。" +
                                        "把文件放回去就能恢复，或删除这条记录"
                                } else {
                                    when (entry.kind) {
                                        VaultKind.VIDEO -> onPlayVideo(entry)
                                        VaultKind.MUSIC -> onPlayMusic(entry)
                                        VaultKind.IMAGE -> imageTarget = entry
                                        VaultKind.FILE -> detailTarget = entry
                                    }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        VaultCover(entry, demo, coverMode)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            val meta = if (entry.missing) {
                                "文件丢失 · 下载/随播 里的加密文件不见了"
                            } else {
                                buildList {
                                    add(vaultKindLabel(entry.kind))
                                    if (entry.sizeBytes > 0) add(formatSize(entry.sizeBytes))
                                    if (entry.durationMs > 0) add(formatDuration(entry.durationMs))
                                    if (entry.width > 0 && entry.height > 0) {
                                        add("${entry.width}×${entry.height}")
                                    }
                                }.joinToString(" · ")
                            }
                            Text(
                                meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (entry.missing) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val progressDuration = if (entry.progressDurationMs > 0) {
                                entry.progressDurationMs
                            } else {
                                entry.durationMs
                            }
                            val showProgress = !entry.missing &&
                                entry.kind == VaultKind.VIDEO &&
                                entry.progressPositionMs > 1_000 &&
                                !isFinished(entry.progressPositionMs, progressDuration)
                            if (showProgress) {
                                val fraction = progressFraction(
                                    entry.progressPositionMs, progressDuration,
                                )
                                Spacer(Modifier.height(7.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(
                                                Color(0xFF9E9E9E).copy(alpha = 0.55f),
                                            ),
                                    ) {
                                        if (fraction > 0f) {
                                            Box(
                                                Modifier
                                                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                                    .fillMaxHeight()
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(
                                                        MaterialTheme.colorScheme.primary,
                                                    ),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (progressDuration > entry.progressPositionMs) {
                                            "还剩 " + formatDuration(
                                                progressDuration - entry.progressPositionMs,
                                            )
                                        } else {
                                            "看到 " + formatDuration(
                                                entry.progressPositionMs,
                                            )
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        if (busyId == entry.id) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(AppIcons.MoreVert, contentDescription = "更多操作")
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("移出隐私空间") },
                                    leadingIcon = { Icon(AppIcons.Download, contentDescription = null) },
                                    enabled = !entry.missing,
                                    onClick = {
                                        menu = false
                                        export(entry)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("删除") },
                                    leadingIcon = { Icon(AppIcons.Trash, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        if (!demo) deleteTarget = entry
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            icon = { Icon(AppIcons.Trash, contentDescription = null) },
            title = { Text(if (entry.missing) "删除这条记录？" else "删除这个文件？") },
            text = {
                Text(
                    if (entry.missing) {
                        "「${entry.name}」的加密文件已经不见了，删除后这条记录也没了。"
                    } else {
                        "「${entry.name}」会从隐私空间里彻底删除，找不回来。"
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    scope.launch {
                        val result = Vault.deleteEntry(context, entry.id)
                        message = result.fold(
                            onSuccess = { "已删除" },
                            onFailure = { it.message ?: "删除失败" },
                        )
                    }
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            },
        )
    }

    detailTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { detailTarget = null },
            icon = { Icon(vaultKindIcon(entry.kind), contentDescription = null) },
            title = { Text(entry.name) },
            text = {
                Column {
                    Text("类型：${vaultKindLabel(entry.kind)}")
                    if (entry.sizeBytes > 0) Text("大小：${formatSize(entry.sizeBytes)}")
                    if (entry.addedAt > 0) {
                        Text(
                            "存入时间：" + java.text.SimpleDateFormat(
                                "yyyy-MM-dd HH:mm", java.util.Locale.CHINA,
                            ).format(java.util.Date(entry.addedAt)),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("这类文件不能在隐私空间里直接打开，移出后就能正常用了。")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    detailTarget = null
                    export(entry)
                }) { Text("移出隐私空间") }
            },
            dismissButton = {
                TextButton(onClick = { detailTarget = null }) { Text("关闭") }
            },
        )
    }

    imageTarget?.let { entry ->
        VaultImageViewer(entry = entry, demo = demo, onClose = { imageTarget = null })
    }

    if (showChangePin) {
        VaultChangePinDialog(
            onDismiss = { showChangePin = false },
            onDone = { msg ->
                showChangePin = false
                message = msg
            },
        )
    }
}

@Composable
private fun VaultImageViewer(entry: VaultEntry, demo: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    var bitmap by remember(entry.id) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(entry.id) { mutableStateOf(false) }
    LaunchedEffect(entry.id) {
        if (demo) return@LaunchedEffect
        val temp = Vault.decryptToTempFile(context, entry)
        bitmap = withContext(Dispatchers.IO) {
            temp?.let { decodeDownsampled(it, 2048) }
        }
        temp?.delete()
        if (bitmap == null) failed = true
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp),
                ) {
                    IconButton(onClick = onClose) {
                        Icon(AppIcons.ArrowBack, contentDescription = "返回")
                    }
                    Text(
                        entry.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { onClose() },
                ) {
                    val bmp = bitmap
                    when {
                        bmp != null -> Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = entry.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                        failed -> Text("这张图片打不开")
                        demo -> Icon(
                            AppIcons.ImageIcon, contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> CircularProgressIndicator()
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultChangePinDialog(onDismiss: () -> Unit, onDone: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var oldPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        icon = { Icon(AppIcons.Lock, contentDescription = null) },
        title = { Text("修改密码") },
        text = {
            Column {
                VaultPinField(oldPin, { oldPin = it }, "旧密码", enabled = !busy)
                Spacer(Modifier.height(12.dp))
                VaultPinField(newPin, { newPin = it }, "新密码（4-12 位数字）", enabled = !busy)
                Spacer(Modifier.height(12.dp))
                VaultPinField(confirm, { confirm = it }, "再输一次新密码", enabled = !busy)
                if (error.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "忘记新密码，里面的文件同样找不回来。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    when {
                        newPin.length < 4 -> error = "新密码至少 4 位数字"
                        newPin != confirm -> error = "两次输入的新密码不一样"
                        else -> {
                            busy = true
                            error = ""
                            scope.launch {
                                val result = Vault.changePin(context, oldPin, newPin)
                                busy = false
                                result.onSuccess { onDone("密码已修改") }
                                    .onFailure { error = it.message ?: "修改失败" }
                            }
                        }
                    }
                },
            ) { Text("修改") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") }
        },
    )
}

/**
 * 移入隐私空间：先确认（列出文件、说明后果）-> 没设置先设置；已解锁直接存入，
 * 不再验密码；锁着只解锁一次（优先指纹，自动弹框）-> 逐个存入（删原文件要
 * 系统同意时，先说明这是移动、再弹系统框，拒绝就回滚那个文件）。
 * 全部成功才回调 onDone；有失败就留在弹窗里说明原因，不回调。
 */
@Composable
fun VaultImportDialog(
    items: List<VaultImportItem>,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
    onExpectExternalUi: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // confirm / setup / unlock / importing / failed
    var phase by remember { mutableStateOf("confirm") }
    var progressText by remember { mutableStateOf("") }
    var failures by remember { mutableStateOf<List<String>>(emptyList()) }
    var successCount by remember { mutableIntStateOf(0) }
    var consentDeferred by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    // 系统删除框弹出前的说明（系统框文案改不了，先在这里说清这是移动）
    var consentExplainName by remember { mutableStateOf<String?>(null) }
    var consentExplainDeferred by remember {
        mutableStateOf<CompletableDeferred<Boolean>?>(null)
    }

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        onExpectExternalUi(false)
        consentDeferred?.complete(result.resultCode == Activity.RESULT_OK)
        consentDeferred = null
    }

    fun startImport() {
        // 解锁回调只走一次、存入只跑一份，免得重复验证/重复存入
        if (phase == "importing") return
        phase = "importing"
        failures = emptyList()
        successCount = 0
        scope.launch {
            val failed = mutableListOf<String>()
            var ok = 0
            items.forEachIndexed { index, item ->
                progressText = "正在存入 ${index + 1}/${items.size}：${item.name}"
                when (val result = Vault.importItem(context, item, deleteOriginal = true)) {
                    is VaultImportResult.Success -> ok++
                    is VaultImportResult.NeedDeleteConsent -> {
                        // 加密副本和清单都已落盘，只差删原位置那份。系统删除框
                        // 只会问「删除？」，先在这里说清这是移动再弹它
                        progressText = "「${item.name}」已存入隐私空间，接下来删原位置的那份"
                        val explainDeferred = CompletableDeferred<Boolean>()
                        consentExplainDeferred = explainDeferred
                        consentExplainName = item.name
                        // 说明停留期间切后台不锁空间，免得回来确认删除时钥匙没了、
                        // 回滚不了；继续时这个标记直接交给系统删除框，取消才清掉
                        onExpectExternalUi(true)
                        val proceed = explainDeferred.await()
                        consentExplainName = null
                        consentExplainDeferred = null
                        if (!proceed) onExpectExternalUi(false)
                        val granted = if (!proceed) {
                            false
                        } else {
                            progressText =
                                "这是移动：请同意删除原位置的那份，隐私空间里的保留"
                            val deferred = CompletableDeferred<Boolean>()
                            consentDeferred = deferred
                            onExpectExternalUi(true)
                            runCatching {
                                consentLauncher.launch(
                                    IntentSenderRequest.Builder(result.intentSender).build(),
                                )
                            }.onFailure {
                                onExpectExternalUi(false)
                                deferred.complete(false)
                            }
                            deferred.await()
                        }
                        Vault.confirmDeleteOriginal(context, result.entryId, granted)
                        if (granted) ok++
                        else failed += "「${item.name}」：你取消了删除原文件，这个文件没有存入，原文件还在原处"
                    }
                    is VaultImportResult.Failure -> failed += "「${item.name}」：${result.message}"
                }
            }
            successCount = ok
            if (failed.isEmpty()) {
                onDone(
                    if (items.size == 1) "已存入隐私空间"
                    else "已存入隐私空间（$ok 个文件）",
                )
                onDismiss()
            } else {
                failures = failed
                phase = "failed"
            }
        }
    }

    fun proceedAfterConfirm() {
        if (Vault.isSetup(context)) {
            // 锁着也能直接移入：公钥加密存入，不弹指纹、不输密码
            startImport()
            phase = "importing"
            return
        }
        // 没设置时先看下载/随播 里有没有以前的隐私空间要认领
        scope.launch {
            val decision = withContext(Dispatchers.IO) {
                Vault.publicClaimDecision(context)
            }
            phase = if (decision == VaultClaimDecision.CLAIMABLE) "claim" else "setup"
        }
    }

    AlertDialog(
        onDismissRequest = { if (phase != "importing") onDismiss() },
        icon = { Icon(AppIcons.Shield, contentDescription = null) },
        title = {
            Text(
                when {
                    consentExplainName != null -> "这是移动，不是复制"
                    phase == "setup" -> "先设置隐私空间密码"
                    phase == "claim" -> "先认领以前的隐私空间"
                    phase == "unlock" -> "先解锁隐私空间"
                    phase == "importing" -> "正在存入隐私空间"
                    phase == "failed" -> "有些文件没存进去"
                    else -> "存入隐私空间？"
                },
            )
        },
        text = {
            when (phase) {
                "confirm" -> Column {
                    Text(
                        "下面 ${items.size} 个文件会被加密移入隐私空间（这是移动，不是复制）：" +
                            "加密文件放在下载/随播 文件夹里，文件名是随机编号、看不出内容；" +
                            "存入成功后原位置的那份会删掉，只能在隐私空间里打开；以后可以再移出来。",
                    )
                    Spacer(Modifier.height(12.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        items.forEach { item ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                            ) {
                                Icon(
                                    vaultKindIcon(item.kind), contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        item.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val meta = buildList {
                                        add(vaultKindLabel(item.kind))
                                        if (item.sizeBytes > 0) add(formatSize(item.sizeBytes))
                                        if (item.durationMs > 0) add(formatDuration(item.durationMs))
                                    }.joinToString(" · ")
                                    Text(
                                        meta,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                "setup" -> VaultImportSetupInline { startImport() }
                "claim" -> VaultImportClaimInline { startImport() }
                "unlock" -> VaultImportUnlockInline(onExpectExternalUi) { startImport() }
                "importing" -> if (consentExplainName != null) {
                    Column {
                        Text(
                            "「$consentExplainName」已经加密存入隐私空间。接下来系统会弹窗" +
                                "问要不要删除原位置的那份——这是移动：同意后原位置的删掉、" +
                                "隐私空间里的保留；取消则这个文件不存入，原文件留在原处。",
                        )
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(progressText)
                    }
                }
                "failed" -> Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    if (successCount > 0) {
                        Text("已成功存入 $successCount 个。下面这些没存进去，原文件都还在原处：")
                        Spacer(Modifier.height(8.dp))
                    }
                    failures.forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        },
        confirmButton = {
            when {
                consentExplainName != null -> Button(
                    onClick = { consentExplainDeferred?.complete(true) },
                ) { Text("知道了，继续") }
                phase == "confirm" -> Button(onClick = { proceedAfterConfirm() }) {
                    Text("确认移入")
                }
                phase == "failed" -> TextButton(onClick = onDismiss) { Text("知道了") }
                else -> {}
            }
        },
        dismissButton = {
            when {
                consentExplainName != null -> TextButton(
                    onClick = { consentExplainDeferred?.complete(false) },
                ) { Text("不移入这个文件") }
                phase == "confirm" || phase == "setup" || phase == "claim" ||
                    phase == "unlock" ->
                    TextButton(onClick = onDismiss) { Text("取消") }
                else -> {}
            }
        },
    )
}

/** 移入弹窗里的内嵌认领：下载/随播 里有以前的隐私空间，输原密码认领后继续存入。 */
@Composable
private fun VaultImportClaimInline(onReady: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column {
        Text(
            "下载/随播 文件夹里有以前的隐私空间。输原来的密码认领回来，" +
                "然后就会把文件存进去。",
        )
        Spacer(Modifier.height(14.dp))
        VaultPinField(pin, { pin = it }, "原来的密码", enabled = !busy)
        if (error.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(error, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(14.dp))
        Button(
            enabled = !busy,
            onClick = {
                if (pin.isEmpty()) {
                    error = "请先输入原来的密码"
                    return@Button
                }
                busy = true
                error = ""
                scope.launch {
                    val result = Vault.claimWithPin(context, pin)
                    busy = false
                    result.onSuccess { onReady() }
                        .onFailure { error = it.message ?: "认领失败" }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("认领并存入") }
    }
}

/** 移入弹窗里的内嵌设置密码（紧凑版，逻辑与 VaultTab 设置页一致）。 */
@Composable
private fun VaultImportSetupInline(onReady: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column {
        Text(
            "隐私空间还没有密码。设置后文件才能加密存入下载/随播，" +
                "卸载重装输密码能认领回来。忘记密码里面的文件找不回来，请记牢。",
        )
        Spacer(Modifier.height(14.dp))
        VaultPinField(pin, { pin = it }, "设置密码（4-12 位数字）", enabled = !busy)
        Spacer(Modifier.height(10.dp))
        VaultPinField(confirm, { confirm = it }, "再输一次确认", enabled = !busy)
        if (error.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(error, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(14.dp))
        Button(
            enabled = !busy,
            onClick = {
                when {
                    pin.length < 4 -> error = "密码至少 4 位数字"
                    pin != confirm -> error = "两次输入的密码不一样"
                    else -> {
                        busy = true
                        error = ""
                        scope.launch {
                            val result = Vault.setup(context, pin)
                            busy = false
                            result.onSuccess { onReady() }
                                .onFailure { error = it.message ?: "设置失败" }
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("设置密码并存入") }
    }
}

/**
 * 移入弹窗里的内嵌解锁：只在锁着时出现一次。已开指纹就直接弹指纹框
 * （不用先点按钮、不用输密码），取消/失败才改输密码；解锁成功立刻继续移入。
 */
@Composable
private fun VaultImportUnlockInline(
    onExpectExternalUi: (Boolean) -> Unit,
    onReady: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val biometricReady = Vault.biometricAvailable(context)
    var showPin by remember { mutableStateOf(!biometricReady) }
    var biometricShowing by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    val pinVisible = showPin || !biometricReady

    fun readyOnce() {
        if (finished) return
        finished = true
        onReady()
    }

    fun tryBiometric() {
        if (biometricShowing || finished) return
        biometricShowing = true
        launchVaultBiometricUnlock(
            context = context,
            onExpectExternalUi = onExpectExternalUi,
            onSuccess = {
                biometricShowing = false
                readyOnce()
            },
            onError = { message ->
                biometricShowing = false
                showPin = true
                if (message != null) error = message
            },
        )
    }

    // 锁着移入：用户主动移入才直接弹指纹，只弹一次；关弹窗就取消。
    LaunchedEffect(Unit) {
        if (biometricReady) tryBiometric()
    }
    DisposableEffect(Unit) {
        onDispose { Vault.cancelBiometricPrompt() }
    }

    Column {
        Text(
            if (biometricReady && !pinVisible) {
                "隐私空间锁着，验证指纹后就会开始存入，不用输密码。"
            } else {
                "隐私空间锁着，解锁后就会开始存入。"
            },
        )
        Spacer(Modifier.height(14.dp))
        if (pinVisible) {
            VaultPinField(pin, { pin = it }, "密码", enabled = !busy)
            if (error.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(error, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(14.dp))
            Button(
                enabled = !busy,
                onClick = {
                    if (pin.isEmpty()) {
                        error = "请先输入密码"
                        return@Button
                    }
                    busy = true
                    error = ""
                    scope.launch {
                        val result = Vault.unlockWithPin(context, pin)
                        busy = false
                        result.onSuccess { readyOnce() }
                            .onFailure { error = it.message ?: "解锁失败" }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("解锁并存入") }
            if (biometricReady) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { tryBiometric() },
                    enabled = !biometricShowing,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("指纹解锁") }
            }
        } else {
            if (error.isNotBlank()) {
                Text(error, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(10.dp))
            }
            Button(
                onClick = { tryBiometric() },
                enabled = !biometricShowing,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("指纹解锁并存入") }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = { showPin = true },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("用密码解锁") }
        }
    }
}
