package app.shipinbofangqi.player

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Base64

/**
 * 隐私空间的公共存储层：加密文件放在公共「下载/随播」文件夹里，
 * 卸载重装后还在，输原密码就能认领回来。
 *
 * 公共文件夹里只有三类文件，内容全是密文或包裹后的钥匙：
 * - `<随机编号>.suiboenc`：每个文件的加密数据，文件名不露原标题；
 * - `vault-meta.suiboenc` / `vault-meta-bak.suiboenc`：加密清单 +
 *   密码包裹的保险箱钥匙等恢复材料（见 [VaultBundle]）；
 * - `<随机编号>.locked.suiboenc`：锁着移入的条目记录（混合加密）。
 *
 * 留在 App 私有目录的：指纹包裹（绑系统钥匙串，重装本来就失效）、
 * 试错计数/锁定等待、操作记录 journal、下载待存入的明文、明文临时文件。
 * 密码学强度不变：文件仍是 AES-GCM 分块加密，清单仍用保险箱钥匙加密，
 * 保险箱钥匙仍被 PBKDF2 推导的钥匙包裹——只是包裹材料从私有目录
 * 挪到了公共文件夹，别人拿到文件也只能靠猜密码硬试。
 */

// ---------------------------------------------------------------------------
// 文件名与布局（纯逻辑，可单元测试）
// ---------------------------------------------------------------------------

internal object VaultPublicNames {
    const val RELATIVE_PATH = "Download/随播"
    const val META_NAME = "vault-meta.suiboenc"
    const val META_BAK_NAME = "vault-meta-bak.suiboenc"
    const val BLOB_SUFFIX = ".suiboenc"
    const val LOCKED_SUFFIX = ".locked.suiboenc"

    /** 加密文件名：随机编号（条目 id 本身就是随机 UUID），不露原标题。 */
    fun blobName(entryId: String): String = "$entryId$BLOB_SUFFIX"

    fun lockedRecordName(entryId: String): String = "$entryId$LOCKED_SUFFIX"

    fun isMetaName(name: String): Boolean = name == META_NAME || name == META_BAK_NAME

    fun isLockedRecordName(name: String): Boolean =
        name.endsWith(LOCKED_SUFFIX) && name.length > LOCKED_SUFFIX.length

    fun lockedRecordId(name: String): String? =
        if (isLockedRecordName(name)) name.removeSuffix(LOCKED_SUFFIX) else null

    /** 是不是某个条目的加密文件（清单/锁着记录不算），是就返回条目 id。 */
    fun blobEntryId(name: String): String? {
        if (isMetaName(name) || isLockedRecordName(name)) return null
        if (!name.endsWith(BLOB_SUFFIX)) return null
        val id = name.removeSuffix(BLOB_SUFFIX)
        return id.takeIf { it.isNotBlank() && !it.contains('/') && !it.contains(' ') }
    }

    fun isVaultPublicName(name: String): Boolean =
        isMetaName(name) || isLockedRecordName(name) || blobEntryId(name) != null

    /** MediaStore 的 RELATIVE_PATH 有的带尾斜杠，统一去掉再比较。 */
    fun normalizeRelativePath(path: String?): String =
        (path ?: "").trim().trim('/')

    fun isInVaultFolder(relativePath: String?): Boolean =
        normalizeRelativePath(relativePath) == RELATIVE_PATH
}

// ---------------------------------------------------------------------------
// 公共清单包（vault-meta.suiboenc 的内容）
// ---------------------------------------------------------------------------

/**
 * 公共清单包：恢复隐私空间需要的全部材料。
 *
 * - [metaEncrypted]：加密清单原文（和私有 meta.enc 同格式，保险箱钥匙加密）；
 * - 盐 + 密码包裹的保险箱钥匙：输原密码就能解出保险箱钥匙；
 * - RSA 公钥明文、RSA 私钥被保险箱钥匙包裹：锁着移入的条目靠它恢复；
 * - 不放指纹包裹（绑旧安装的系统钥匙串，重装后解不开，放了也没用，
 *   认领后输密码进去重新开启即可）；
 * - 不放试错计数（放公共文件夹别人改个数字就能绕过等待，计数留私有）。
 */
internal class VaultBundle(
    val generation: Long,
    val vaultId: String,
    val configFingerprint: String,
    val salt: ByteArray,
    val pinWrapIv: ByteArray,
    val pinWrappedKey: ByteArray,
    val rsaPublicKey: ByteArray?,
    val rsaPrivateWrapIv: ByteArray?,
    val rsaPrivateWrapped: ByteArray?,
    val metaEncrypted: ByteArray,
)

internal object VaultBundleCodec {
    private const val FORMAT = "suibo-vault-meta"
    private const val VERSION = 2

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun unb64(text: String?): ByteArray? =
        text?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }

    /** 配置指纹：判断公共清单包和本机配置是不是同一个保险箱（不露钥匙本身）。 */
    fun configFingerprint(salt: ByteArray, pinWrappedKey: ByteArray): String =
        VaultCrypto.sha256Hex(salt + pinWrappedKey)

    fun encode(bundle: VaultBundle): ByteArray {
        val json = JsonMini.write(
            linkedMapOf<String, Any?>(
                "format" to FORMAT,
                "version" to VERSION,
                "generation" to bundle.generation,
                "vaultId" to bundle.vaultId,
                "configFingerprint" to bundle.configFingerprint,
                "salt" to b64(bundle.salt),
                "pinWrapIv" to b64(bundle.pinWrapIv),
                "pinWrappedKey" to b64(bundle.pinWrappedKey),
                "rsaPublicKey" to bundle.rsaPublicKey?.let { b64(it) },
                "rsaPrivateWrapIv" to bundle.rsaPrivateWrapIv?.let { b64(it) },
                "rsaPrivateWrapped" to bundle.rsaPrivateWrapped?.let { b64(it) },
                "metaEnc" to b64(bundle.metaEncrypted),
            ),
        )
        return json.toByteArray(Charsets.UTF_8)
    }

    /** 解析清单包；格式不对/字段缺失返回 null（调用方改用备份包）。 */
    fun decode(bytes: ByteArray): VaultBundle? = runCatching {
        val root = JsonMini.parse(String(bytes, Charsets.UTF_8)) as? Map<*, *>
            ?: return null
        if (root["format"] as? String != FORMAT) return null
        val salt = unb64(root["salt"] as? String) ?: return null
        val pinWrapIv = unb64(root["pinWrapIv"] as? String) ?: return null
        val pinWrappedKey = unb64(root["pinWrappedKey"] as? String) ?: return null
        val metaEncrypted = unb64(root["metaEnc"] as? String) ?: return null
        if (salt.isEmpty() || pinWrapIv.size != 12 || pinWrappedKey.isEmpty() ||
            metaEncrypted.isEmpty()
        ) {
            return null
        }
        VaultBundle(
            generation = (root["generation"] as? Number)?.toLong() ?: 0,
            vaultId = root["vaultId"] as? String ?: "",
            configFingerprint = root["configFingerprint"] as? String ?: "",
            salt = salt,
            pinWrapIv = pinWrapIv,
            pinWrappedKey = pinWrappedKey,
            rsaPublicKey = unb64(root["rsaPublicKey"] as? String),
            rsaPrivateWrapIv = unb64(root["rsaPrivateWrapIv"] as? String),
            rsaPrivateWrapped = unb64(root["rsaPrivateWrapped"] as? String),
            metaEncrypted = metaEncrypted,
        )
    }.getOrNull()

    /**
     * 清单包和本机配置是不是同一个保险箱：优先比 vaultId（改密码不变），
     * 老数据没有 vaultId 时比配置指纹。都对不上就是别人的/另一份数据，
     * 绝不能覆盖它。
     */
    fun matchesConfig(
        bundle: VaultBundle,
        configVaultId: String,
        configFingerprint: String,
    ): Boolean {
        if (bundle.vaultId.isNotBlank() && configVaultId.isNotBlank()) {
            return bundle.vaultId == configVaultId
        }
        if (bundle.configFingerprint.isNotBlank() && configFingerprint.isNotBlank()) {
            return bundle.configFingerprint == configFingerprint
        }
        // 两边都没有可比的标记（极老数据）：宁可当成不匹配，也不覆盖
        return false
    }
}

// ---------------------------------------------------------------------------
// 锁着移入的条目记录（公共文件夹版，混合加密）
// ---------------------------------------------------------------------------

/**
 * 锁着移入时条目记录也放公共文件夹，这样卸载重装认领后也能合并回来。
 * 记录里有原文件名，绝不能明文放：随机钥匙加密记录、RSA 公钥包随机钥匙，
 * 只有解锁拿到私钥才能读。
 */
internal object VaultLockedRecordCodec {
    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun unb64(text: String?): ByteArray? =
        text?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }

    fun encode(entry: VaultEntry, sha: String, rsaPublicKey: ByteArray): ByteArray {
        val recordKey = VaultCrypto.randomBytes(32)
        try {
            val entryJson = VaultCrypto.entriesToJson(listOf(entry), mapOf(entry.id to sha))
            val data = VaultCrypto.encryptBytes(recordKey, entryJson.toByteArray(Charsets.UTF_8))
            val wrapped = VaultCrypto.rsaWrapFileKey(rsaPublicKey, recordKey)
            return JsonMini.write(
                linkedMapOf<String, Any?>(
                    "format" to "suibo-vault-locked",
                    "version" to 1,
                    "wrappedKey" to b64(wrapped),
                    "data" to b64(data),
                ),
            ).toByteArray(Charsets.UTF_8)
        } finally {
            recordKey.fill(0)
        }
    }

    fun decode(
        bytes: ByteArray,
        rsaPrivateKey: ByteArray,
    ): Pair<VaultEntry, Map<String, String>>? = runCatching {
        val root = JsonMini.parse(String(bytes, Charsets.UTF_8)) as? Map<*, *>
            ?: return null
        if (root["format"] as? String != "suibo-vault-locked") return null
        val wrapped = unb64(root["wrappedKey"] as? String) ?: return null
        val data = unb64(root["data"] as? String) ?: return null
        val recordKey = VaultCrypto.rsaUnwrapFileKey(rsaPrivateKey, wrapped)
        try {
            val plain = VaultCrypto.decryptBytes(recordKey, data)
            val (entries, sha) = VaultCrypto.entriesFromJson(String(plain, Charsets.UTF_8))
            val entry = entries.firstOrNull() ?: return null
            entry to sha
        } finally {
            recordKey.fill(0)
        }
    }.getOrNull()
}

// ---------------------------------------------------------------------------
// 迁移状态机 / 认领判定 / 丢失判定（纯逻辑，可单元测试）
// ---------------------------------------------------------------------------

internal enum class VaultPublicBlobState {
    /** 公共文件夹里没有这个文件。 */
    ABSENT,

    /** 有，但还是未发布状态（IS_PENDING，写到一半被杀留下的半成品）。 */
    PENDING,

    /** 有且已发布，但还没校验过内容对不对。 */
    PRESENT_UNVERIFIED,

    /** 有且已发布，整份哈希和私有原件一致。 */
    PRESENT_VERIFIED,

    /** 有且已发布，但内容和私有原件对不上（半成品/被改过）。 */
    PRESENT_MISMATCH,
}

internal enum class VaultMigrationAction {
    /** 已经在公共文件夹且私有副本已清，什么都不用做。 */
    DONE,

    /** 把私有加密文件复制到公共文件夹（写未发布状态）。 */
    COPY_TO_PUBLIC,

    /** 公共副本已在，整份校验（哈希）确认和私有原件一致。 */
    VERIFY_PUBLIC,

    /** 公共副本是半成品/对不上，删掉它重新复制（私有原件还在，不丢）。 */
    DISCARD_PUBLIC_AND_RECOPY,

    /** 校验已过：把清单里的存储位置更新为公共文件夹（提交点）。 */
    COMMIT_META,

    /** 清单已提交：删掉私有旧副本。 */
    DELETE_PRIVATE,

    /** 私有原件不见了、公共副本校验通过：直接提交清单认领公共副本。 */
    COMMIT_PUBLIC_ONLY,

    /** 两边都没有文件了：条目如实标丢失，不崩、不删记录。 */
    REPORT_MISSING,
}

/**
 * 单个条目的迁移下一步。顺序铁律：复制 → 整份校验 → 更新清单 → 才删旧的。
 * 任一步失败/被杀，下次按现场状态重新算下一步，幂等续跑：
 * - 清单还没提交（storage 不是 public）时私有原件是准绳，公共副本
 *   对不上就丢弃重拷，绝不删私有；
 * - 清单已提交后公共副本是准绳，私有副本只是待清的重复件，
 *   但删之前仍要求公共副本校验通过，免得把唯一完好的删掉。
 */
internal fun planVaultMigrationStep(
    metaStorage: String,
    privateExists: Boolean,
    publicState: VaultPublicBlobState,
): VaultMigrationAction {
    val committed = metaStorage == "public"
    return when {
        !privateExists && publicState == VaultPublicBlobState.ABSENT ->
            VaultMigrationAction.REPORT_MISSING

        !privateExists && publicState == VaultPublicBlobState.PENDING ->
            // 私有没了、公共还是半成品：没有完好副本可拷，只能如实标丢失
            // （半成品先留着，不删，万一是误判还能人工找回）
            VaultMigrationAction.REPORT_MISSING

        !privateExists && publicState == VaultPublicBlobState.PRESENT_MISMATCH ->
            VaultMigrationAction.REPORT_MISSING

        !privateExists -> // 公共副本在（未校验或已校验），私有没了
            if (committed && publicState == VaultPublicBlobState.PRESENT_VERIFIED) {
                VaultMigrationAction.DONE
            } else if (publicState == VaultPublicBlobState.PRESENT_VERIFIED) {
                VaultMigrationAction.COMMIT_PUBLIC_ONLY
            } else {
                VaultMigrationAction.VERIFY_PUBLIC
            }

        committed && publicState == VaultPublicBlobState.PRESENT_VERIFIED ->
            VaultMigrationAction.DELETE_PRIVATE

        committed && publicState == VaultPublicBlobState.PRESENT_UNVERIFIED ->
            VaultMigrationAction.VERIFY_PUBLIC

        committed -> // 清单已提交但公共副本没了/半成品/对不上，私有还在：重新复制修复
            VaultMigrationAction.COPY_TO_PUBLIC

        publicState == VaultPublicBlobState.ABSENT ->
            VaultMigrationAction.COPY_TO_PUBLIC

        publicState == VaultPublicBlobState.PENDING ||
            publicState == VaultPublicBlobState.PRESENT_MISMATCH ->
            VaultMigrationAction.DISCARD_PUBLIC_AND_RECOPY

        publicState == VaultPublicBlobState.PRESENT_UNVERIFIED ->
            VaultMigrationAction.VERIFY_PUBLIC

        else -> VaultMigrationAction.COMMIT_META // PRESENT_VERIFIED 且未提交
    }
}

/** 条目文件还在不在：公共或私有任意一份完好副本在，就算没丢。 */
internal fun vaultEntryMissing(publicExists: Boolean, privateExists: Boolean): Boolean =
    !publicExists && !privateExists

internal enum class VaultClaimDecision {
    /** 本机已有隐私空间配置，走正常解锁，不用认领。 */
    ALREADY_SETUP,

    /** 本机没配置、公共文件夹有清单包：引导输原密码认领。 */
    CLAIMABLE,

    /** 本机没配置、只有加密文件没有清单包：解不开，只能放弃重设。 */
    ORPHAN_BLOBS_ONLY,

    /** 什么都没有：正常首次设置。 */
    FRESH_SETUP,
}

internal fun decideVaultClaim(
    hasPrivateConfig: Boolean,
    hasPublicBundle: Boolean,
    publicBlobCount: Int,
): VaultClaimDecision = when {
    hasPrivateConfig -> VaultClaimDecision.ALREADY_SETUP
    hasPublicBundle -> VaultClaimDecision.CLAIMABLE
    publicBlobCount > 0 -> VaultClaimDecision.ORPHAN_BLOBS_ONLY
    else -> VaultClaimDecision.FRESH_SETUP
}

/** 输错密码的等待秒数：错满 5 次起 30 秒，每次翻倍，最多半小时。 */
internal fun vaultLockoutWaitSec(failCount: Int): Long {
    if (failCount < 5) return 0
    val shift = (failCount - 5).coerceAtMost(6)
    return (30L shl shift).coerceAtMost(1800)
}

// ---------------------------------------------------------------------------
// 随机读：播放边解密边播、拖进度取帧都要按位置读加密文件
// ---------------------------------------------------------------------------

/**
 * 按位置读的通道封装。MediaStore 文件用 openFileDescriptor 拿到
 * FileChannel 做定位读；普通文件（旧安卓公共目录/私有旧副本）用
 * RandomAccessFile 的通道。定位读不移动共享位置，多线程安全。
 */
internal class VaultRandomReader private constructor(
    private val channel: FileChannel,
    val size: Long,
    private val closeables: List<Closeable>,
) : Closeable {

    /** 从 position 起读满 buffer；文件不够长就抛 IOException。 */
    fun readFullyAt(position: Long, buffer: ByteArray) {
        val byteBuffer = ByteBuffer.wrap(buffer)
        var offset = position
        while (byteBuffer.hasRemaining()) {
            val read = channel.read(byteBuffer, offset)
            if (read < 0) throw IOException("加密文件不完整")
            offset += read
        }
    }

    override fun close() {
        closeables.forEach { runCatching { it.close() } }
    }

    companion object {
        fun fromFile(file: File): VaultRandomReader {
            val raf = RandomAccessFile(file, "r")
            return VaultRandomReader(raf.channel, raf.length(), listOf(raf))
        }

        fun fromChannel(
            channel: FileChannel,
            size: Long,
            closeables: List<Closeable>,
        ): VaultRandomReader = VaultRandomReader(channel, size, closeables)
    }
}

// ---------------------------------------------------------------------------
// 公共文件夹后端：Android 10+ 走 MediaStore，旧安卓走公共目录文件
// ---------------------------------------------------------------------------

internal data class VaultPublicFile(
    val name: String,
    /** MediaStore uri（Android 10+）；旧安卓为空，用 [file]。 */
    val uri: Uri?,
    /** 公共目录里的真实文件（旧安卓）；Android 10+ 为空。 */
    val file: File?,
    val size: Long,
    /** 还没写完发布（IS_PENDING / .part 临时文件）。 */
    val pending: Boolean,
    val modifiedAt: Long = 0,
)

/**
 * 写公共文件的句柄：先写未发布状态，写完校验过再 [publish]。
 * 中途被杀留下的未发布半成品下次会被清理/重拷，不会冒充完好文件。
 */
internal class VaultPublicWriter internal constructor(
    val name: String,
    private val context: Context,
    private val uri: Uri?,
    private val partFile: File?,
    private val targetFile: File?,
    val output: OutputStream,
) {
    private var published = false

    /** 校验用：读回刚写的内容（未发布状态只有本 App 能读）。 */
    fun openInput(): InputStream? {
        val mediaUri = uri
        val part = partFile
        return when {
            mediaUri != null -> runCatching {
                context.contentResolver.openInputStream(mediaUri)
            }.getOrNull()
            part != null -> runCatching { FileInputStream(part) }.getOrNull()
            else -> null
        }
    }

    /** 发布：MediaStore 清 IS_PENDING；旧安卓把 .part 改名成正式名。 */
    fun publish(): Boolean {
        if (published) return true
        val mediaUri = uri
        val part = partFile
        val target = targetFile
        val ok = when {
            mediaUri != null && Build.VERSION.SDK_INT >= 29 -> runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                context.contentResolver.update(mediaUri, values, null, null) > 0
            }.getOrDefault(false)
            part != null && target != null -> {
                if (target.exists()) target.delete()
                part.renameTo(target)
            }
            else -> false
        }
        if (ok) published = true
        return ok
    }

    /** 放弃这次写入：删掉未发布半成品，不留垃圾。 */
    fun abort() {
        runCatching { output.close() }
        if (!published) {
            val mediaUri = uri
            val part = partFile
            when {
                mediaUri != null -> runCatching {
                    context.contentResolver.delete(mediaUri, null, null)
                }
                part != null -> runCatching { part.delete() }
            }
        }
    }
}

internal object VaultPublicStore {

    private fun useMediaStore(): Boolean = Build.VERSION.SDK_INT >= 29

    /** 旧安卓（9 及以下）的公共目录：Download/随播。需要存储权限。 */
    @Suppress("DEPRECATION")
    private fun publicDir(): File = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        "随播",
    )

    /** 公共存储剩余空间（估算，查不到返回极大值不拦路）。 */
    fun availableBytes(context: Context): Long = runCatching {
        val path = if (useMediaStore()) {
            context.getExternalFilesDir(null)?.absolutePath
                ?: Environment.getExternalStorageDirectory().absolutePath
        } else {
            publicDir().absolutePath
        }
        StatFs(path).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    /** 列出 下载/随播 里所有随播加密文件（含未发布的半成品）。 */
    fun list(context: Context): List<VaultPublicFile> {
        return if (useMediaStore()) listMediaStore(context) else listLegacyDir()
    }

    private fun listMediaStore(context: Context): List<VaultPublicFile> {
        if (Build.VERSION.SDK_INT < 29) return emptyList()
        val result = mutableListOf<VaultPublicFile>()
        runCatching {
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.SIZE,
                MediaStore.Downloads.RELATIVE_PATH,
                MediaStore.Downloads.IS_PENDING,
                MediaStore.Downloads.DATE_MODIFIED,
            )
            context.contentResolver.query(
                collection, projection,
                "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
                arrayOf("%${VaultPublicNames.BLOB_SUFFIX}"), null,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndex(MediaStore.Downloads.SIZE)
                val pathCol = cursor.getColumnIndex(MediaStore.Downloads.RELATIVE_PATH)
                val pendingCol = cursor.getColumnIndex(MediaStore.Downloads.IS_PENDING)
                val modifiedCol = cursor.getColumnIndex(MediaStore.Downloads.DATE_MODIFIED)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol) ?: continue
                    if (!VaultPublicNames.isVaultPublicName(name)) continue
                    val relativePath = if (pathCol >= 0) cursor.getString(pathCol) else null
                    if (!VaultPublicNames.isInVaultFolder(relativePath)) continue
                    result += VaultPublicFile(
                        name = name,
                        uri = ContentUris.withAppendedId(collection, cursor.getLong(idCol)),
                        file = null,
                        size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) {
                            cursor.getLong(sizeCol)
                        } else {
                            0
                        },
                        pending = pendingCol >= 0 && cursor.getInt(pendingCol) != 0,
                        modifiedAt = if (modifiedCol >= 0 && !cursor.isNull(modifiedCol)) {
                            cursor.getLong(modifiedCol) * 1000
                        } else {
                            0
                        },
                    )
                }
            }
        }
        return result
    }

    private fun listLegacyDir(): List<VaultPublicFile> {
        val dir = publicDir()
        val files = runCatching { dir.listFiles() }.getOrNull() ?: return emptyList()
        return files.filter { it.isFile }.mapNotNull { file ->
            val isPart = file.name.endsWith(".part")
            val name = if (isPart) file.name.removeSuffix(".part") else file.name
            if (!VaultPublicNames.isVaultPublicName(name)) return@mapNotNull null
            VaultPublicFile(
                name = name,
                uri = null,
                file = file,
                size = file.length(),
                pending = isPart,
                modifiedAt = file.lastModified(),
            )
        }
    }

    /**
     * 同名可能有多份（用户手动复制过、系统改名等）：优先已发布的，
     * 再优先大的、新的。删除时则删全部同名，免得留影子。
     */
    fun findAll(context: Context, name: String): List<VaultPublicFile> =
        list(context).filter { it.name == name }
            .sortedWith(
                compareBy<VaultPublicFile> { it.pending }
                    .thenByDescending { it.size }
                    .thenByDescending { it.modifiedAt },
            )

    fun find(context: Context, name: String): VaultPublicFile? =
        findAll(context, name).firstOrNull()

    fun exists(context: Context, name: String): Boolean =
        findAll(context, name).any { !it.pending }

    fun openInput(context: Context, file: VaultPublicFile): InputStream? = when {
        file.uri != null -> runCatching {
            context.contentResolver.openInputStream(file.uri)
        }.getOrNull()
        file.file != null -> runCatching { FileInputStream(file.file) }.getOrNull()
        else -> null
    }

    fun openInputByName(context: Context, name: String): InputStream? =
        find(context, name)?.let { openInput(context, it) }

    fun readBytes(context: Context, name: String): ByteArray? =
        openInputByName(context, name)?.use { it.readBytes() }

    /** 随机读打开公共文件；文件不在/打不开返回 null。 */
    fun openRandomReader(context: Context, name: String): VaultRandomReader? {
        val file = find(context, name)?.takeIf { !it.pending } ?: return null
        return openRandomReader(context, file)
    }

    fun openRandomReader(context: Context, file: VaultPublicFile): VaultRandomReader? {
        return when {
            file.uri != null -> runCatching {
                val pfd = context.contentResolver.openFileDescriptor(file.uri, "r")
                    ?: return null
                val stream = FileInputStream(pfd.fileDescriptor)
                val channel = stream.channel
                VaultRandomReader.fromChannel(
                    channel, channel.size(), listOf(stream, pfd),
                )
            }.getOrNull()
            file.file != null -> runCatching {
                VaultRandomReader.fromFile(file.file)
            }.getOrNull()
            else -> null
        }
    }

    /**
     * 新建一个公共文件开始写（未发布状态）。同名已存在时先删旧的——
     * 调用方保证旧的可以丢（半成品/对不上/回滚重拷），完好文件不要走这里。
     * 建不了抛 IOException（旧安卓多半是没存储权限）。
     */
    fun createWriter(context: Context, name: String): VaultPublicWriter {
        delete(context, name)
        return if (useMediaStore()) {
            createMediaStoreWriter(context, name)
        } else {
            createLegacyWriter(context, name)
        }
    }

    private fun createMediaStoreWriter(context: Context, name: String): VaultPublicWriter {
        check(Build.VERSION.SDK_INT >= 29) { "旧安卓不能走 MediaStore" }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, VaultPublicNames.RELATIVE_PATH)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("在下载文件夹里建不了文件")
        // 系统若因重名/后缀规则改了名，这个文件就对不上清单了，宁可失败回滚
        val actualName = runCatching {
            resolver.query(
                uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        if (actualName != null && actualName != name) {
            runCatching { resolver.delete(uri, null, null) }
            throw IOException("系统把文件名改成了 $actualName，没法存入隐私空间")
        }
        val output = runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: run {
                runCatching { resolver.delete(uri, null, null) }
                throw IOException("打不开下载文件夹里的文件写入")
            }
        return VaultPublicWriter(name, context, uri, null, null, output)
    }

    private fun createLegacyWriter(context: Context, name: String): VaultPublicWriter {
        val dir = publicDir()
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("建不了 Download/随播 文件夹（旧安卓需要存储权限）")
        }
        val part = File(dir, "$name.part")
        val output = try {
            FileOutputStream(part)
        } catch (e: Exception) {
            throw IOException("写不了 Download/随播 文件夹（旧安卓需要存储权限）")
        }
        return VaultPublicWriter(name, context, null, part, File(dir, name), output)
    }

    /**
     * 覆盖写一个小文件（清单包/锁着记录）：已存在就原地截断重写，
     * 不存在就新建发布。同名多余副本顺手清掉，免得认领时读到旧的。
     */
    fun writeBytes(context: Context, name: String, bytes: ByteArray): Boolean {
        val existing = findAll(context, name)
        val target = existing.firstOrNull()
        if (target == null) {
            val writer = runCatching { createWriter(context, name) }.getOrNull()
                ?: return false
            return try {
                writer.output.use { out ->
                    out.write(bytes)
                    out.flush()
                }
                writer.publish()
            } catch (e: Exception) {
                writer.abort()
                false
            }
        }
        val ok = when {
            target.uri != null -> runCatching {
                context.contentResolver.openOutputStream(target.uri, "wt")?.use { out ->
                    out.write(bytes)
                    out.flush()
                } != null
            }.getOrDefault(false)
            target.file != null -> runCatching {
                // 旧安卓：先写临时文件再改名覆盖，中途被杀旧文件还在。
                // 现有文件本身就是 .part 半成品时换个临时名，免得自己删自己。
                val dir = target.file.parentFile
                val destination = File(dir, name)
                val part = if (target.file.name == "$name.part") {
                    File(dir, "$name.part2")
                } else {
                    File(dir, "$name.part")
                }
                FileOutputStream(part).use { out ->
                    out.write(bytes)
                    out.flush()
                    runCatching { out.fd.sync() }
                }
                if (destination.exists() && destination != part) destination.delete()
                if (target.file != destination && target.file != part) {
                    target.file.delete()
                }
                part.renameTo(destination)
            }.getOrDefault(false)
            else -> false
        }
        if (ok) {
            // 发布状态确保是已发布（上次写到一半被杀可能还是未发布）
            publish(context, target)
            existing.drop(1).forEach { deleteOne(context, it) }
        }
        return ok
    }

    /** 把未发布文件发布（迁移校验过后、或恢复时确认完好后）。 */
    fun publish(context: Context, file: VaultPublicFile): Boolean {
        if (!file.pending) return true
        return when {
            file.uri != null && Build.VERSION.SDK_INT >= 29 -> runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                context.contentResolver.update(file.uri, values, null, null) > 0
            }.getOrDefault(false)
            file.file != null -> runCatching {
                val target = File(file.file.parentFile, file.name)
                if (target.exists()) target.delete()
                file.file.renameTo(target)
            }.getOrDefault(false)
            else -> false
        }
    }

    fun deleteOne(context: Context, file: VaultPublicFile): Boolean {
        val deleted = when {
            file.uri != null -> runCatching {
                context.contentResolver.delete(file.uri, null, null) > 0
            }.getOrDefault(false)
            file.file != null -> runCatching {
                !file.file.exists() || file.file.delete()
            }.getOrDefault(false)
            else -> false
        }
        return deleted
    }

    /** 删掉全部同名文件；返回 true 表示确实一个都不剩了。 */
    fun delete(context: Context, name: String): Boolean {
        val all = findAll(context, name)
        if (all.isEmpty()) return true
        all.forEach { deleteOne(context, it) }
        return findAll(context, name).isEmpty()
    }
}
