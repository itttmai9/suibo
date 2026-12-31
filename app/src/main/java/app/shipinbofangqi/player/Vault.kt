package app.shipinbofangqi.player

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import java.io.RandomAccessFile
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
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
 * 文件名、大小、时长、原位置等信息（meta.enc）也加密存。
 * 只有 journal.json 是明文，里面只有操作记录（编号、临时文件名、
 * 原文件地址，下载待存入的还带文件名），用来在中断/崩溃后恢复，
 * 不丢文件。明文临时文件只出现在：音乐/图片打开时解密到私有目录的
 * 临时文件、生成封面时的一次性临时文件，锁定时全部删掉。
 */

enum class VaultKind { VIDEO, MUSIC, IMAGE, FILE }

data class VaultEntry(
    val id: String, val name: String, val kind: VaultKind,
    val sizeBytes: Long, val durationMs: Long = 0, val width: Int = 0, val height: Int = 0,
    val mimeType: String = "", val originalPath: String = "", val addedAt: Long = 0,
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

    fun entriesToJson(entries: List<VaultEntry>, shaById: Map<String, String>): String {
        val list = entries.map { e ->
            linkedMapOf<String, Any?>(
                "id" to e.id, "name" to e.name, "kind" to e.kind.name,
                "sizeBytes" to e.sizeBytes, "durationMs" to e.durationMs,
                "width" to e.width, "height" to e.height,
                "mimeType" to e.mimeType, "originalPath" to e.originalPath,
                "addedAt" to e.addedAt, "sha" to (shaById[e.id] ?: ""),
            )
        }
        return JsonMini.write(linkedMapOf<String, Any?>("version" to 1, "entries" to list))
    }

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
    val op: String,           // import / pending
    val entryId: String,
    val tempName: String = "",
    val phase: String = "",   // encrypting / pending-delete / pending-import
    val originalUri: String = "",
    val name: String = "",    // 只有下载待存入才记（存入时要用）
    val kind: String = "",
    val mimeType: String = "",
    val sizeBytes: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
)

internal enum class VaultRecoveryActionType {
    DELETE_TEMP, DELETE_BLOB, KEEP_PENDING_DELETE, KEEP_PENDING_IMPORT, DROP_JOURNAL,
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
): List<VaultRecoveryAction> {
    val actions = mutableListOf<VaultRecoveryAction>()
    val referencedBlobs = mutableSetOf<String>()
    val referencedTemps = mutableSetOf<String>()
    for (entry in journal) {
        when {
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
                    if (entry.entryId in blobIds) {
                        actions += VaultRecoveryAction(
                            VaultRecoveryActionType.DELETE_BLOB, entry.entryId,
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
                if (entry.entryId in blobIds && entry.entryId !in metaIds) {
                    actions += VaultRecoveryAction(
                        VaultRecoveryActionType.DELETE_BLOB, entry.entryId,
                    )
                }
                actions += VaultRecoveryAction(
                    VaultRecoveryActionType.DROP_JOURNAL, entry.entryId, entry.tempName,
                )
            }
        }
    }
    // 没人认领的孤儿加密文件/临时文件（meta 里没有、journal 也没提）删掉，
    // 它们对应的原文件都还在，不会丢东西。
    for (blobId in blobIds) {
        if (blobId !in metaIds && blobId !in referencedBlobs &&
            journal.none { it.entryId == blobId }
        ) {
            actions += VaultRecoveryAction(VaultRecoveryActionType.DELETE_BLOB, blobId)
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
    @Volatile private var vaultKey: ByteArray? = null
    @Volatile private var entriesCache: List<VaultEntry> = emptyList()
    @Volatile private var shaCache: Map<String, String> = emptyMap()
    @Volatile private var appContext: Context? = null
    // 正在播放的解密数据源数量：锁定时如果还在播，先把界面锁上，
    // 钥匙等播放结束（数据源关闭）再真正销毁，免得播到一半断掉。
    @Volatile private var openDataSources = 0
    @Volatile private var pendingKeyWipe = false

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
    private fun configFile(context: Context) = File(vaultDir(context), "vault.json")
    private fun metaFile(context: Context) = File(vaultDir(context), "meta.enc")
    private fun journalFile(context: Context) = File(vaultDir(context), "journal.json")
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
        var failCount: Int = 0,
        var lockoutUntil: Long = 0,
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
                failCount = (root["failCount"] as? Number)?.toInt() ?: 0,
                lockoutUntil = (root["lockoutUntil"] as? Number)?.toLong() ?: 0,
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
                "failCount" to config.failCount,
                "lockoutUntil" to config.lockoutUntil,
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

    // ---- 元数据（加密） ----

    private fun loadMeta(context: Context, key: ByteArray) {
        val file = metaFile(context)
        if (!file.exists() || file.length() == 0L) {
            entriesCache = emptyList()
            shaCache = emptyMap()
            return
        }
        val plain = VaultCrypto.decryptBytes(key, file.readBytes())
        val (entries, sha) = VaultCrypto.entriesFromJson(String(plain, Charsets.UTF_8))
        entriesCache = entries.sortedByDescending { it.addedAt }
        shaCache = sha
    }

    private fun saveMeta(context: Context, key: ByteArray) {
        val json = VaultCrypto.entriesToJson(entriesCache, shaCache)
        atomicWrite(metaFile(context), VaultCrypto.encryptBytes(key, json.toByteArray(Charsets.UTF_8)))
        entriesVersion.intValue++
    }

    // ---- 中断恢复 ----

    /**
     * 解锁后清理上次中断留下的半成品，并重试删掉「已存入但原文件还没删」的原文件
     * （删不掉的保留记录，不硬来）。下载待存入的保留，等 processPendingImports。
     */
    private fun recover(context: Context) {
        runCatching {
            val journal = readJournal(context)
            val blobIds = blobsDir(context).listFiles()
                ?.map { it.name.removeSuffix(".enc") }?.toSet() ?: emptySet()
            val tempNames = tmpDir(context).listFiles()?.map { it.name }?.toSet() ?: emptySet()
            val pendingNames = pendingDir(context).listFiles()?.map { it.name }?.toSet() ?: emptySet()
            val actions = planVaultRecovery(
                journal, entriesCache.map { it.id }.toSet(), blobIds, tempNames, pendingNames,
            )
            val keep = mutableListOf<VaultJournalEntry>()
            for (action in actions) {
                when (action.type) {
                    VaultRecoveryActionType.DELETE_TEMP ->
                        File(tmpDir(context), action.tempName).delete()
                    VaultRecoveryActionType.DELETE_BLOB ->
                        blobFile(context, action.entryId).delete()
                    VaultRecoveryActionType.KEEP_PENDING_IMPORT ->
                        journal.firstOrNull { it.entryId == action.entryId }?.let { keep += it }
                    VaultRecoveryActionType.KEEP_PENDING_DELETE -> {
                        val entry = journal.firstOrNull { it.entryId == action.entryId }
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
            writeJournal(context, keep)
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
        runCatching {
            mutex.withLock {
                val key = VaultCrypto.randomBytes(32)
                val salt = VaultCrypto.randomBytes(16)
                val kek = VaultCrypto.deriveKek(pin, salt)
                val (iv, wrapped) = VaultCrypto.wrapKey(kek, key)
                kek.fill(0)
                writeConfig(ctx, Config(salt = salt, pinWrapIv = iv, pinWrappedKey = wrapped))
                vaultKey = key
                pendingKeyWipe = false
                entriesCache = emptyList()
                shaCache = emptyMap()
                saveMeta(ctx, key)
                _unlocked.value = true
                entriesVersion.intValue++
                recover(ctx)
            }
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
                if (config.failCount >= 5) {
                    val shift = (config.failCount - 5).coerceAtMost(6)
                    val waitSec = (30L shl shift).coerceAtMost(1800)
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
                if (config.failCount >= 5) {
                    val shift = (config.failCount - 5).coerceAtMost(6)
                    config.lockoutUntil = System.currentTimeMillis() +
                        (30L shl shift).coerceAtMost(1800) * 1000
                }
                writeConfig(ctx, config)
                return@withContext Result.failure(IllegalStateException("旧密码不对"))
            }
            runCatching {
                mutex.withLock {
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
                }
                Unit
            }.also {
                // 已解锁时 vaultKey 是另一份数组，这里这份用完就销毁
                if (vaultKey !== key) key.fill(0)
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
        _unlocked.value = false
        entriesCache = emptyList()
        shaCache = emptyMap()
        entriesVersion.intValue++
        pendingKeyWipe = true
        val token = ++lockGraceToken
        Thread {
            Thread.sleep(15_000)
            synchronized(this) {
                if (token == lockGraceToken && openDataSources == 0 && !_unlocked.value) {
                    vaultKey?.fill(0)
                    vaultKey = null
                    pendingKeyWipe = false
                }
            }
        }.apply { isDaemon = true }.start()
        appContext?.let { clearTempFiles(it) }
    }

    internal fun onDataSourceOpened() {
        synchronized(this) { openDataSources++ }
    }

    internal fun onDataSourceClosed() {
        synchronized(this) {
            openDataSources = (openDataSources - 1).coerceAtLeast(0)
            if (openDataSources == 0 && pendingKeyWipe) {
                vaultKey?.fill(0)
                vaultKey = null
                pendingKeyWipe = false
            }
        }
    }

    /** 当前钥匙的副本（调用方用完销毁）；没解锁返回 null。 */
    private fun keyCopy(): ByteArray? =
        if (_unlocked.value) vaultKey?.copyOf() else null

    fun entries(): List<VaultEntry> =
        if (_unlocked.value) entriesCache else emptyList()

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
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: BiometricPrompt.AuthenticationResult,
                    ) {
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
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
            true
        } catch (e: Exception) {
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
     * 存入一个文件：查空间 -> 加密到私有目录 -> 解密校验完整性 ->
     * 记入清单 -> 最后才删原文件。任何一步失败，原文件都原样不动。
     * 删原文件需要用户在系统弹窗里同意时返回 NeedDeleteConsent，
     * 界面拿到结果后必须调用 confirmDeleteOriginal（拒绝会回滚加密副本）。
     */
    suspend fun importItem(
        context: Context, item: VaultImportItem, deleteOriginal: Boolean = true,
    ): VaultImportResult = withContext(Dispatchers.IO) {
        val ctx = remember(context)
        val key = keyCopy()
            ?: return@withContext VaultImportResult.Failure("请先解锁隐私空间")
        try {
            mutex.withLock {
                importItemLocked(ctx, item, deleteOriginal, key)
            }
        } finally {
            key.fill(0)
        }
    }

    private fun importItemLocked(
        context: Context, item: VaultImportItem, deleteOriginal: Boolean, key: ByteArray,
    ): VaultImportResult {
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
        val available = runCatching {
            StatFs(context.filesDir.absolutePath).availableBytes
        }.getOrDefault(Long.MAX_VALUE)
        val needed = (size * 1.05).toLong() + 16L * 1024 * 1024
        if (available < needed) {
            return VaultImportResult.Failure(
                "手机剩余空间不够（需要约 ${formatSize(needed)}，只剩 ${formatSize(available)}），" +
                    "清理一些空间再试，原文件没有动",
            )
        }

        val id = UUID.randomUUID().toString()
        val tempName = "$id.part"
        val tempFile = File(tmpDir(context), tempName)
        journalUpsert(
            context,
            VaultJournalEntry(
                op = "import", entryId = id, tempName = tempName,
                phase = "encrypting", originalUri = item.uriString,
            ),
        )
        return try {
            val input: InputStream = when {
                sourceFile != null && sourceFile.exists() -> FileInputStream(sourceFile)
                uri != null -> context.contentResolver.openInputStream(uri)
                    ?: throw IOException("打不开这个文件")
                else -> throw IOException("打不开这个文件")
            }
            val plainSha = input.use { stream ->
                FileOutputStream(tempFile).use { out ->
                    val sha = VaultCrypto.encryptStream(
                        stream, out, key, id.toByteArray(Charsets.UTF_8), size,
                    )
                    out.flush()
                    runCatching { out.fd.sync() }
                    sha
                }
            }
            // 完整性校验：把加密副本完整解密一遍（不落盘），指纹对不上就放弃
            val verifySha = FileInputStream(tempFile).use { stream ->
                VaultCrypto.decryptStream(stream, null, key, id.toByteArray(Charsets.UTF_8))
            }
            if (verifySha != plainSha) {
                tempFile.delete()
                journalRemove(context, id, "import")
                return VaultImportResult.Failure("存入时校验没通过，已放弃，原文件没有动")
            }
            val blob = blobFile(context, id)
            if (!tempFile.renameTo(blob)) {
                tempFile.copyTo(blob, overwrite = true)
                tempFile.delete()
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
            )
            entriesCache = listOf(entry) + entriesCache
            shaCache = shaCache + (id to plainSha)
            saveMeta(context, key)

            if (!deleteOriginal) {
                journalRemove(context, id, "import")
                return VaultImportResult.Success(entry)
            }
            journalUpsert(
                context,
                VaultJournalEntry(
                    op = "import", entryId = id, tempName = tempName,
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
            tempFile.delete()
            // 清单里已经记了的不能回滚（文件在保险箱里是安全的），只清 journal
            if (entriesCache.none { it.id == id }) {
                blobFile(context, id).delete()
                journalRemove(context, id, "import")
            }
            VaultImportResult.Failure("存入失败：${e.message ?: "未知原因"}，原文件没有动")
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

    /**
     * 系统删除同意弹窗的结果。granted=false（用户拒绝）就回滚：
     * 删掉加密副本和清单记录，原文件原样保留，等于没存入过。
     */
    suspend fun confirmDeleteOriginal(
        context: Context, entryId: String, granted: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val ctx = remember(context)
        val key = keyCopy()
            ?: return@withContext Result.failure(IllegalStateException("隐私空间已锁定"))
        try {
            mutex.withLock {
                if (granted) {
                    // 用户同意后系统已经把原文件删了，这里只清记录
                    journalRemove(ctx, entryId, "import")
                    Result.success(Unit)
                } else {
                    entriesCache = entriesCache.filter { it.id != entryId }
                    shaCache = shaCache - entryId
                    saveMeta(ctx, key)
                    blobFile(ctx, entryId).delete()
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
                    val blob = blobFile(ctx, entryId)
                    if (!blob.exists()) {
                        return@withLock Result.failure(
                            IllegalStateException("这个文件的数据不见了，移不出来"),
                        )
                    }
                    // 先解密到私有临时文件并校验，确认完好再往外放
                    val plainTmp = File(plainTmpDir(ctx), "export-$entryId.tmp")
                    try {
                        val sha = FileInputStream(blob).use { input ->
                            FileOutputStream(plainTmp).use { out ->
                                VaultCrypto.decryptStream(
                                    input, out, key, entryId.toByteArray(Charsets.UTF_8),
                                )
                            }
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
                        entriesCache = entriesCache.filter { it.id != entryId }
                        shaCache = shaCache - entryId
                        saveMeta(ctx, key)
                        blob.delete()
                        journalRemove(ctx, entryId, "import")
                        Result.success(destination)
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
                    entriesCache = entriesCache.filter { it.id != entryId }
                    shaCache = shaCache - entryId
                    saveMeta(ctx, key)
                    blobFile(ctx, entryId).delete()
                    File(thumbsDir(ctx), "$entryId.jpg").delete()
                    journalRemove(ctx, entryId, "import")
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

    /** 解锁后把待存入的下载文件逐个加密存入，返回成功个数。 */
    suspend fun processPendingImports(context: Context): Int = withContext(Dispatchers.IO) {
        val ctx = remember(context)
        if (!_unlocked.value) return@withContext 0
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

    internal fun openBlob(context: Context, entryId: String): Pair<File, ByteArray>? {
        val key = vaultKey ?: return null
        if (!_unlocked.value && !pendingKeyWipe) return null
        val blob = blobFile(context, entryId)
        if (!blob.exists()) return null
        return blob to key
    }

    /**
     * 解密到私有临时文件（音乐/图片打开用）。调用方用完删；
     * 锁定隐私空间时也会统一删掉。注意：这段时间明文在私有目录里，
     * 其他 App 读不到，但这是音乐/图片的取舍（视频不走这条路）。
     */
    suspend fun decryptToTempFile(context: Context, entry: VaultEntry): File? =
        withContext(Dispatchers.IO) {
            val ctx = remember(context)
            val key = keyCopy() ?: return@withContext null
            try {
                val blob = blobFile(ctx, entry.id)
                if (!blob.exists()) return@withContext null
                val ext = entry.name.substringAfterLast('.', "")
                    .takeIf { it.length in 1..8 && it.all { c -> c.isLetterOrDigit() } }
                val out = File(
                    plainTmpDir(ctx),
                    "plain-${entry.id}" + if (ext != null) ".$ext" else "",
                )
                FileInputStream(blob).use { input ->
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
    private var file: RandomAccessFile? = null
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
        val (blob, vaultKey) = Vault.openBlob(context, entryId)
            ?: throw IOException("隐私空间已锁定")
        key = vaultKey
        val raf = RandomAccessFile(blob, "r")
        file = raf
        val header = ByteArray(VaultCrypto.HEADER_BYTES)
        raf.seek(0)
        raf.readFully(header)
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
            val raf = file ?: throw IOException("隐私空间已锁定")
            val frameLen = VaultCrypto.chunkPlainLength(plainSize, index) + VaultCrypto.TAG_BYTES
            val frame = ByteArray(frameLen)
            raf.seek(VaultCrypto.frameOffset(index))
            raf.readFully(frame)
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
        runCatching { file?.close() }
        file = null
        chunkPlain = ByteArray(0)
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
            "存进隐私空间的文件会被加密，原位置和相册里都看不到，只能在这里打开。",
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
                    "忘记密码，里面的文件就找不回来了，没有任何办法恢复。请记牢。",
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

/** 设置成功后问要不要开指纹解锁。 */
@Composable
private fun VaultBiometricOfferContent(
    onExpectExternalUi: (Boolean) -> Unit,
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
        VaultHeader("密码设置好了", "要不要开启指纹解锁？以后打开隐私空间不用输密码，密码仍然保留。")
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

/** 锁定页：输密码或指纹解锁，输错太多次显示等待。 */
@Composable
private fun VaultLockedContent(
    demo: Boolean,
    onExpectExternalUi: (Boolean) -> Unit,
    onUnlocked: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var lockoutSec by remember { mutableStateOf(0L) }
    val biometricReady = demo || Vault.biometricAvailable(context)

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
        if (demo) return
        val activity = context as? FragmentActivity ?: run {
            error = "现在没法用指纹解锁，请输密码"
            return
        }
        val cipher = Vault.biometricCipher(context) ?: run {
            error = "指纹解锁已失效（可能新录了指纹），请先输密码，进去后重新开启"
            return
        }
        onExpectExternalUi(true)
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult,
                ) {
                    onExpectExternalUi(false)
                    val authorized = result.cryptoObject?.cipher
                    if (authorized != null && Vault.completeBiometricUnlock(authorized)) {
                        onUnlocked()
                    } else {
                        error = "指纹解锁失败，请输密码"
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onExpectExternalUi(false)
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED
                    ) {
                        error = "指纹解锁失败，请输密码"
                    }
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("打开隐私空间")
            .setSubtitle("验证指纹")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText("用密码")
            .build()
        runCatching { prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher)) }
            .onFailure {
                onExpectExternalUi(false)
                error = "现在没法用指纹解锁，请输密码"
            }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        VaultHeader("隐私空间已锁定", "输入密码，或用指纹打开。")
        Spacer(Modifier.height(24.dp))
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
            OutlinedButton(onClick = { tryBiometric() }, modifier = Modifier.fillMaxWidth()) {
                Icon(AppIcons.Shield, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("指纹解锁")
            }
        }
    }
}

/** 封面：图片/视频在解锁后生成缩略图（私有目录缓存，锁定时删）；其余用图标。 */
@Composable
private fun VaultCover(entry: VaultEntry, demo: Boolean) {
    val context = LocalContext.current
    var bitmap by remember(entry.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(entry.id, demo) {
        if (demo) return@LaunchedEffect
        if (entry.kind != VaultKind.IMAGE && entry.kind != VaultKind.VIDEO) return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val thumb = Vault.thumbFile(context, entry.id)
                if (thumb.exists() && thumb.length() > 0) {
                    BitmapFactory.decodeFile(thumb.absolutePath)
                } else if (entry.kind == VaultKind.VIDEO && entry.sizeBytes > 200L * 1024 * 1024) {
                    null // 太大的视频不为封面整份解密，用图标
                } else {
                    val temp = Vault.decryptToTempFile(context, entry)
                    try {
                        val bmp = if (temp == null) null else when (entry.kind) {
                            VaultKind.IMAGE -> decodeDownsampled(temp, 320)
                            else -> {
                                val retriever = MediaMetadataRetriever()
                                try {
                                    retriever.setDataSource(temp.absolutePath)
                                    retriever.getFrameAtTime(0)
                                } finally {
                                    retriever.release()
                                }
                            }
                        }
                        if (bmp != null) {
                            runCatching {
                                thumb.outputStream().use { out ->
                                    bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                                }
                            }
                        }
                        bmp
                    } finally {
                        temp?.delete()
                    }
                }
            }.getOrNull()
        }
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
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
    onPlayVideo: (VaultEntry) -> Unit,
    onPlayMusic: (VaultEntry) -> Unit,
    onExpectExternalUi: (Boolean) -> Unit,
) {
    if (demo) {
        when (VaultDemoState.state) {
            "locked" -> VaultLockedContent(demo = true, onExpectExternalUi, onUnlocked = {})
            "setup" -> VaultSetupContent(demo = true, onSetupDone = {})
            else -> VaultListContent(
                entries = demoVaultEntries(), demo = true,
                onPlayVideo = onPlayVideo, onPlayMusic = onPlayMusic,
                onExpectExternalUi = onExpectExternalUi,
            )
        }
        return
    }

    // 离开隐私空间就锁定（正在播的视频等播放结束才真正销毁钥匙，见 Vault.lock）
    DisposableEffect(Unit) {
        onDispose { Vault.lock() }
    }

    val context = LocalContext.current
    val unlocked by Vault.unlocked
    var refresh by remember { mutableIntStateOf(0) }
    var justSetup by remember { mutableStateOf(false) }
    val isSetup = remember(refresh, unlocked) { Vault.isSetup(context) }

    // 解锁后把下载直达的待存入文件自动存进来
    LaunchedEffect(unlocked) {
        if (unlocked) {
            withContext(Dispatchers.IO) { Vault.processPendingImports(context) }
        }
    }

    when {
        !isSetup -> VaultSetupContent(demo = false) {
            justSetup = true
            refresh++
        }
        justSetup && unlocked -> VaultBiometricOfferContent(onExpectExternalUi) {
            justSetup = false
        }
        !unlocked -> VaultLockedContent(demo = false, onExpectExternalUi) { refresh++ }
        else -> {
            // entriesVersion 变化（存入/移出/删除）时重读列表
            val version = Vault.entriesVersion.intValue
            val entries = remember(version, unlocked) { Vault.entries() }
            VaultListContent(
                entries = entries, demo = false,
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
                    "在视频、音乐或文件上选择「存入隐私空间」，文件就会加密存到这里，外面看不到。",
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
                                when (entry.kind) {
                                    VaultKind.VIDEO -> onPlayVideo(entry)
                                    VaultKind.MUSIC -> onPlayMusic(entry)
                                    VaultKind.IMAGE -> imageTarget = entry
                                    VaultKind.FILE -> detailTarget = entry
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        VaultCover(entry, demo)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            val meta = buildList {
                                add(vaultKindLabel(entry.kind))
                                if (entry.sizeBytes > 0) add(formatSize(entry.sizeBytes))
                                if (entry.durationMs > 0) add(formatDuration(entry.durationMs))
                                if (entry.width > 0 && entry.height > 0) {
                                    add("${entry.width}×${entry.height}")
                                }
                            }.joinToString(" · ")
                            Text(
                                meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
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
            title = { Text("删除这个文件？") },
            text = { Text("「${entry.name}」会从隐私空间里彻底删除，找不回来。") },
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
 * 移入隐私空间：先确认（列出文件、说明后果）-> 没设置先设置/锁着先解锁 ->
 * 逐个存入（删原文件要系统同意时弹系统框，拒绝就回滚那个文件）。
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

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        onExpectExternalUi(false)
        consentDeferred?.complete(result.resultCode == Activity.RESULT_OK)
        consentDeferred = null
    }

    fun startImport() {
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
                        progressText = "需要你同意删除原文件：${item.name}"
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
                        val granted = deferred.await()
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
        phase = when {
            !Vault.isSetup(context) -> "setup"
            !Vault.unlocked.value -> "unlock"
            else -> {
                startImport()
                "importing"
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (phase != "importing") onDismiss() },
        icon = { Icon(AppIcons.Shield, contentDescription = null) },
        title = {
            Text(
                when (phase) {
                    "setup" -> "先设置隐私空间密码"
                    "unlock" -> "先解锁隐私空间"
                    "importing" -> "正在存入隐私空间"
                    "failed" -> "有些文件没存进去"
                    else -> "存入隐私空间？"
                },
            )
        },
        text = {
            when (phase) {
                "confirm" -> Column {
                    Text(
                        "下面 ${items.size} 个文件会被加密存入隐私空间。存入后，原位置和相册里都看不到，" +
                            "只能在隐私空间里打开；以后可以再移出来。",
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
                "unlock" -> VaultImportUnlockInline(onExpectExternalUi) { startImport() }
                "importing" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(progressText)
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
            when (phase) {
                "confirm" -> Button(onClick = { proceedAfterConfirm() }) {
                    Text("确认移入")
                }
                "failed" -> TextButton(onClick = onDismiss) { Text("知道了") }
                else -> {}
            }
        },
        dismissButton = {
            when (phase) {
                "confirm", "setup", "unlock" ->
                    TextButton(onClick = onDismiss) { Text("取消") }
                else -> {}
            }
        },
    )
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
        Text("隐私空间还没有密码。设置后文件才能加密存入。忘记密码，里面的文件找不回来，请记牢。")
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

/** 移入弹窗里的内嵌解锁（密码 + 指纹）。 */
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
    Column {
        Text("隐私空间锁着，解锁后就会开始存入。")
        Spacer(Modifier.height(14.dp))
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
                    result.onSuccess { onReady() }
                        .onFailure { error = it.message ?: "解锁失败" }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("解锁并存入") }
        if (Vault.biometricAvailable(context)) {
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    val activity = context as? FragmentActivity ?: run {
                        error = "现在没法用指纹解锁，请输密码"
                        return@OutlinedButton
                    }
                    val cipher = Vault.biometricCipher(context) ?: run {
                        error = "指纹解锁已失效，请输密码"
                        return@OutlinedButton
                    }
                    onExpectExternalUi(true)
                    val prompt = BiometricPrompt(
                        activity,
                        ContextCompat.getMainExecutor(activity),
                        object : BiometricPrompt.AuthenticationCallback() {
                            override fun onAuthenticationSucceeded(
                                result: BiometricPrompt.AuthenticationResult,
                            ) {
                                onExpectExternalUi(false)
                                val authorized = result.cryptoObject?.cipher
                                if (authorized != null &&
                                    Vault.completeBiometricUnlock(authorized)
                                ) {
                                    onReady()
                                } else {
                                    error = "指纹解锁失败，请输密码"
                                }
                            }

                            override fun onAuthenticationError(
                                errorCode: Int, errString: CharSequence,
                            ) {
                                onExpectExternalUi(false)
                            }
                        },
                    )
                    val info = BiometricPrompt.PromptInfo.Builder()
                        .setTitle("打开隐私空间")
                        .setSubtitle("验证指纹")
                        .setAllowedAuthenticators(
                            BiometricManager.Authenticators.BIOMETRIC_STRONG,
                        )
                        .setNegativeButtonText("用密码")
                        .build()
                    runCatching {
                        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
                    }.onFailure {
                        onExpectExternalUi(false)
                        error = "现在没法用指纹解锁，请输密码"
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("指纹解锁") }
        }
    }
}
