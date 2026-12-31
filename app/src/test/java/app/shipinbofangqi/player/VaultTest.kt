package app.shipinbofangqi.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Random

/** 隐私空间纯逻辑测试：加密往返、密码包钥匙、元数据、恢复计划、块偏移。 */
class VaultTest {

    private fun randomBytes(size: Int, seed: Long = 42): ByteArray =
        ByteArray(size).also { Random(seed).nextBytes(it) }

    private fun encrypt(plain: ByteArray, key: ByteArray, aad: String = "entry-1"): ByteArray {
        val out = ByteArrayOutputStream()
        val sha = VaultCrypto.encryptStream(
            ByteArrayInputStream(plain), out, key, aad.toByteArray(Charsets.UTF_8),
            plain.size.toLong(),
        )
        assertEquals(VaultCrypto.sha256Hex(plain), sha)
        return out.toByteArray()
    }

    private fun decrypt(data: ByteArray, key: ByteArray, aad: String = "entry-1"): ByteArray {
        val out = ByteArrayOutputStream()
        val sha = VaultCrypto.decryptStream(
            ByteArrayInputStream(data), out, key, aad.toByteArray(Charsets.UTF_8),
        )
        assertEquals(VaultCrypto.sha256Hex(out.toByteArray()), sha)
        return out.toByteArray()
    }

    @Test
    fun rsaWrapFileKey_roundtrip() {
        // 锁着移入：公钥包文件密钥，私钥解开；错私钥解不开
        val (publicBytes, privateBytes) = VaultCrypto.generateRsaKeyPair()
        val fileKey = VaultCrypto.randomBytes(32)
        val wrapped = VaultCrypto.rsaWrapFileKey(publicBytes, fileKey)
        assertArrayEquals(fileKey, VaultCrypto.rsaUnwrapFileKey(privateBytes, wrapped))
        val (_, otherPrivate) = VaultCrypto.generateRsaKeyPair()
        assertFails { VaultCrypto.rsaUnwrapFileKey(otherPrivate, wrapped) }
        // 条目里的包裹密钥序列化往返不丢
        val entry = VaultEntry(
            id = "e1", name = "a.mp4", kind = VaultKind.VIDEO, sizeBytes = 10,
            wrappedFileKey = java.util.Base64.getEncoder().encodeToString(wrapped),
        )
        val (parsed, _) = VaultCrypto.entriesFromJson(
            VaultCrypto.entriesToJson(listOf(entry), emptyMap()),
        )
        assertEquals(entry.wrappedFileKey, parsed.single().wrappedFileKey)
    }

    @Test
    fun cryptoRoundtrip_emptyAndSmall() {
        val key = VaultCrypto.randomBytes(32)
        for (size in intArrayOf(0, 1, 100, VaultCrypto.CHUNK_BYTES - 1, VaultCrypto.CHUNK_BYTES)) {
            val plain = randomBytes(size, size.toLong())
            val encrypted = encrypt(plain, key)
            assertEquals(VaultCrypto.encryptedSize(size.toLong()), encrypted.size.toLong())
            assertArrayEquals(plain, decrypt(encrypted, key))
        }
    }

    @Test
    fun cryptoRoundtrip_multiChunkLarge() {
        val key = VaultCrypto.randomBytes(32)
        // 3 块多一点：跨块边界 + 最后一块不满
        val plain = randomBytes(VaultCrypto.CHUNK_BYTES * 3 + 12345, 7)
        val encrypted = encrypt(plain, key)
        assertEquals(VaultCrypto.encryptedSize(plain.size.toLong()), encrypted.size.toLong())
        assertArrayEquals(plain, decrypt(encrypted, key))
        // 密文里不应出现明文片段
        val probe = plain.copyOfRange(1000, 1064)
        assertTrue(!encrypted.toList().windowed(probe.size).any { it.toByteArray().contentEquals(probe) })
    }

    @Test
    fun crypto_tamperAndWrongKeyAndWrongAadFail() {
        val key = VaultCrypto.randomBytes(32)
        val plain = randomBytes(VaultCrypto.CHUNK_BYTES + 10, 9)
        val encrypted = encrypt(plain, key)

        val tampered = encrypted.copyOf()
        tampered[VaultCrypto.HEADER_BYTES + 100] =
            (tampered[VaultCrypto.HEADER_BYTES + 100].toInt() xor 1).toByte()
        assertFails { decrypt(tampered, key) }

        assertFails { decrypt(encrypted, VaultCrypto.randomBytes(32)) }
        // 块绑了条目 id，换 id 解不开（防把块搬到别的条目）
        assertFails { decrypt(encrypted, key, aad = "entry-2") }
        // 截断也必须失败，不能解出半截装成功
        assertFails { decrypt(encrypted.copyOf(encrypted.size - 5), key) }
    }

    @Test
    fun chunkFrameOffsetMath() {
        val chunk = VaultCrypto.CHUNK_BYTES.toLong()
        val tag = VaultCrypto.TAG_BYTES.toLong()
        assertEquals(0, VaultCrypto.chunkCount(0))
        assertEquals(1, VaultCrypto.chunkCount(1))
        assertEquals(1, VaultCrypto.chunkCount(chunk))
        assertEquals(2, VaultCrypto.chunkCount(chunk + 1))
        assertEquals(VaultCrypto.HEADER_BYTES.toLong(), VaultCrypto.frameOffset(0))
        assertEquals(VaultCrypto.HEADER_BYTES + chunk + tag, VaultCrypto.frameOffset(1))
        assertEquals(VaultCrypto.HEADER_BYTES + 5 * (chunk + tag), VaultCrypto.frameOffset(5))
        val plainSize = chunk * 2 + 100
        assertEquals(VaultCrypto.CHUNK_BYTES, VaultCrypto.chunkPlainLength(plainSize, 0))
        assertEquals(VaultCrypto.CHUNK_BYTES, VaultCrypto.chunkPlainLength(plainSize, 1))
        assertEquals(100, VaultCrypto.chunkPlainLength(plainSize, 2))
        assertEquals(
            VaultCrypto.HEADER_BYTES + plainSize + 3 * tag,
            VaultCrypto.encryptedSize(plainSize),
        )
    }

    @Test
    fun randomAccessChunkDecrypt_matchesSlice() {
        // 模拟播放器拖进度：只解中间一块，应与原文对应片段一致
        val key = VaultCrypto.randomBytes(32)
        val plain = randomBytes(VaultCrypto.CHUNK_BYTES * 4 + 999, 11)
        val encrypted = encrypt(plain, key)
        val (baseIv, plainSize) = VaultCrypto.parseHeader(
            encrypted.copyOfRange(0, VaultCrypto.HEADER_BYTES),
        )
        assertEquals(plain.size.toLong(), plainSize)
        for (index in longArrayOf(0, 2, 4)) {
            val frameStart = VaultCrypto.frameOffset(index).toInt()
            val frameLen = VaultCrypto.chunkPlainLength(plainSize, index) + VaultCrypto.TAG_BYTES
            val frame = encrypted.copyOfRange(frameStart, frameStart + frameLen)
            val chunkPlain = VaultCrypto.decryptChunk(
                frame, key, baseIv, index, "entry-1".toByteArray(Charsets.UTF_8),
            )
            val from = (index * VaultCrypto.CHUNK_BYTES).toInt()
            assertArrayEquals(plain.copyOfRange(from, from + chunkPlain.size), chunkPlain)
        }
    }

    @Test
    fun pinWrap_wrongPinFails() {
        val vaultKey = VaultCrypto.randomBytes(32)
        val salt = VaultCrypto.randomBytes(16)
        val kek = VaultCrypto.deriveKek("135790", salt)
        val (iv, wrapped) = VaultCrypto.wrapKey(kek, vaultKey)
        assertArrayEquals(vaultKey, VaultCrypto.unwrapKey(kek, iv, wrapped))

        val wrongKek = VaultCrypto.deriveKek("135791", salt)
        assertFails { VaultCrypto.unwrapKey(wrongKek, iv, wrapped) }
        // 盐不同，同一密码也解不开
        val otherSaltKek = VaultCrypto.deriveKek("135790", VaultCrypto.randomBytes(16))
        assertFails { VaultCrypto.unwrapKey(otherSaltKek, iv, wrapped) }
    }

    @Test
    fun changePin_oldFailsNewWorksDataStillDecrypts() {
        // 模拟改密码：同一把保险箱钥匙换个包法，文件密文不动
        val vaultKey = VaultCrypto.randomBytes(32)
        val plain = randomBytes(VaultCrypto.CHUNK_BYTES + 77, 13)
        val encrypted = encrypt(plain, vaultKey)

        val oldSalt = VaultCrypto.randomBytes(16)
        val (oldIv, oldWrapped) = VaultCrypto.wrapKey(
            VaultCrypto.deriveKek("111111", oldSalt), vaultKey,
        )
        // 改密码：旧密码解出钥匙，新密码重新包
        val recovered = VaultCrypto.unwrapKey(
            VaultCrypto.deriveKek("111111", oldSalt), oldIv, oldWrapped,
        )
        val newSalt = VaultCrypto.randomBytes(16)
        val (newIv, newWrapped) = VaultCrypto.wrapKey(
            VaultCrypto.deriveKek("222222", newSalt), recovered,
        )

        // 旧密码解不开新包
        assertFails {
            VaultCrypto.unwrapKey(VaultCrypto.deriveKek("111111", newSalt), newIv, newWrapped)
        }
        // 新密码解出的钥匙能解原文件
        val keyFromNew = VaultCrypto.unwrapKey(
            VaultCrypto.deriveKek("222222", newSalt), newIv, newWrapped,
        )
        assertArrayEquals(plain, decrypt(encrypted, keyFromNew))
    }

    @Test
    fun metadataRoundtrip_chineseNamesAndKinds() {
        val entries = listOf(
            VaultEntry(
                id = "a1", name = "海边旅行「跨年」记录.mp4", kind = VaultKind.VIDEO,
                sizeBytes = 1_258_291_200, durationMs = 2_430_000,
                width = 3840, height = 2160, mimeType = "video/mp4",
                originalPath = "/storage/emulated/0/DCIM/旅行/海边.mp4",
                addedAt = 1_767_000_000_000,
                progressPositionMs = 754_000,
                progressDurationMs = 2_430_000,
                progressUpdatedAt = 1_767_000_100_000,
            ),
            VaultEntry(
                id = "b2", name = "引号\"反斜杠\\换行\n制表\t.flac", kind = VaultKind.MUSIC,
                sizeBytes = 123, mimeType = "audio/flac", addedAt = 5,
            ),
            VaultEntry(id = "c3", name = "证件扫描.pdf", kind = VaultKind.FILE, sizeBytes = 9),
            VaultEntry(id = "d4", name = "合影.jpg", kind = VaultKind.IMAGE, sizeBytes = 8),
        )
        val sha = mapOf("a1" to "abc123", "b2" to "def456")
        val json = VaultCrypto.entriesToJson(entries, sha)
        val (parsed, parsedSha) = VaultCrypto.entriesFromJson(json)
        assertEquals(entries, parsed)
        assertEquals(sha, parsedSha)

        // 元数据本身加密存：密文里不应出现文件名
        val key = VaultCrypto.randomBytes(32)
        val encrypted = VaultCrypto.encryptBytes(key, json.toByteArray(Charsets.UTF_8))
        assertTrue(!String(encrypted, Charsets.ISO_8859_1).contains("海边"))
        val restored = String(VaultCrypto.decryptBytes(key, encrypted), Charsets.UTF_8)
        assertEquals(entries, VaultCrypto.entriesFromJson(restored).first)
    }

    @Test
    fun recovery_interruptedImportCleansHalfDone() {
        // 加密到一半被杀：临时文件删掉，完整加密文件找回，journal 清掉
        val journal = listOf(
            VaultJournalEntry(
                op = "import", entryId = "x1", tempName = "x1.part",
                phase = "encrypting", originalUri = "content://media/1",
            ),
        )
        val actions = planVaultRecovery(
            journal, metaIds = emptySet(), blobIds = setOf("x1"),
            tempNames = setOf("x1.part"), pendingNames = emptySet(),
        )
        assertTrue(actions.any { it.type == VaultRecoveryActionType.DELETE_TEMP && it.tempName == "x1.part" })
        assertTrue(actions.any { it.type == VaultRecoveryActionType.REBUILD_ORPHAN && it.entryId == "x1" })
        assertTrue(actions.any { it.type == VaultRecoveryActionType.DROP_JOURNAL && it.entryId == "x1" })
    }

    @Test
    fun recovery_pendingDeleteAndPendingImportKept() {
        val journal = listOf(
            VaultJournalEntry(
                op = "import", entryId = "keep1", tempName = "keep1.part",
                phase = "pending-delete", originalUri = "content://media/2",
            ),
            VaultJournalEntry(
                op = "pending", entryId = "p1", tempName = "p1.bin",
                phase = "pending-import", name = "下载的视频.mp4", kind = "VIDEO",
            ),
            VaultJournalEntry(
                op = "pending", entryId = "p2", tempName = "p2.bin",
                phase = "pending-import", name = "不见了.mp4", kind = "VIDEO",
            ),
        )
        val actions = planVaultRecovery(
            journal, metaIds = setOf("keep1"), blobIds = setOf("keep1", "orphan"),
            tempNames = setOf("stray.part"), pendingNames = setOf("p1.bin"),
        )
        // 已存入未删原文件：保留记录，加密文件不能删
        assertTrue(actions.any { it.type == VaultRecoveryActionType.KEEP_PENDING_DELETE && it.entryId == "keep1" })
        assertTrue(actions.none { it.type == VaultRecoveryActionType.REBUILD_ORPHAN && it.entryId == "keep1" })
        // 待存入文件还在：保留；文件不见了：清记录
        assertTrue(actions.any { it.type == VaultRecoveryActionType.KEEP_PENDING_IMPORT && it.entryId == "p1" })
        assertTrue(actions.any { it.type == VaultRecoveryActionType.DROP_JOURNAL && it.entryId == "p2" })
        // 孤儿加密文件找回（绝不能删，可能是唯一一份），临时文件清掉
        assertTrue(actions.any { it.type == VaultRecoveryActionType.REBUILD_ORPHAN && it.entryId == "orphan" })
        assertTrue(actions.any { it.type == VaultRecoveryActionType.DELETE_TEMP && it.tempName == "stray.part" })
    }

    @Test
    fun ivForChunk_uniquePerIndex() {
        val baseIv = VaultCrypto.randomBytes(12)
        val ivs = (0L..100L).map { VaultCrypto.ivForChunk(baseIv, it).toList() }
        assertEquals(101, ivs.toSet().size)
        assertNotEquals(
            VaultCrypto.ivForChunk(baseIv, 1).toList(),
            VaultCrypto.ivForChunk(baseIv, 256).toList(),
        )
    }

    private fun assertFails(block: () -> Unit) {
        try {
            block()
            fail("应该抛异常")
        } catch (e: Exception) {
            // 预期失败
        }
    }
}
