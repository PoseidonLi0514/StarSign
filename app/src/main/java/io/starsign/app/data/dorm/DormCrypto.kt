package io.starsign.app.data.dorm

import io.starsign.app.utilities.requirePredictable
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 寝室端到端加密（v2）极简对称原语：
 * - 单群对称密钥 roomKey（256-bit，Base64URL 无填充 43 字符），仅通过 SuperLink #k= 离线传递，永不上传服务器；
 * - 账号载荷使用 AES-256-GCM 加密，AAD 绑定 "starsign-dorm:v2:$dormId:$phoneHash"，防跨寝室/跨槽位密文替换；
 * - 手机号盲匹配哈希 phoneHash = Hex(HMAC-SHA256(roomKey, "starsign-dorm-phone:v2:$dormId:$phone"))，供服务端零明文去重与认领。
 */
internal object DormCrypto {
    private const val AES_KEY_BYTES = 32
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val PAYLOAD_AAD_PREFIX = "starsign-dorm:v2"
    private const val PHONE_HASH_PREFIX = "starsign-dorm-phone:v2"

    private val secureRandom = SecureRandom()

    data class EncryptedBlob(
        val ivB64: String,
        val ciphertextB64: String
    )

    fun generateMemberId(): String =
        "mem_${randomBytes(12).joinToString("") { "%02x".format(it) }}"

    fun generateDormId(): String =
        "dorm_${randomBytes(12).joinToString("") { "%02x".format(it) }}"

    fun generateMemberIdentitySecret(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(32))

    fun generateRoomKey(): ByteArray = randomBytes(AES_KEY_BYTES)

    /** 使用 Base64URL 无填充编码（43 字符），与 SuperLink `#k=` 片段保持统一格式。 */
    fun encodeRoomKey(roomKey: ByteArray): String {
        requirePredictable(roomKey.size == AES_KEY_BYTES) { "寝室密钥长度异常" }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(roomKey)
    }

    fun decodeRoomKey(roomKeyB64Url: String): ByteArray {
        val trimmed = roomKeyB64Url.trim()
        requirePredictable(trimmed.isNotEmpty()) { "缺少寝室密钥" }
        val decoded = runCatching { Base64.getUrlDecoder().decode(trimmed) }.getOrNull()
        requirePredictable(decoded != null && decoded.size == AES_KEY_BYTES) { "寝室密钥格式或长度异常" }
        return decoded
    }

    fun canDecodeRoomKey(roomKeyB64Url: String): Boolean =
        runCatching { decodeRoomKey(roomKeyB64Url) }.isSuccess

    /** 计算手机号盲哈希，用于服务端零明文去重及预导入/推荐账号自动认领。 */
    fun computePhoneHash(roomKey: ByteArray, dormId: String, phoneNumber: String): String {
        requirePredictable(roomKey.size == AES_KEY_BYTES) { "寝室密钥长度异常" }
        val normalizedPhone = phoneNumber.trim()
        requirePredictable(dormId.isNotBlank() && normalizedPhone.isNotEmpty()) { "计算盲哈希缺少必要参数" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(roomKey, "HmacSHA256"))
        val digest = mac.doFinal("$PHONE_HASH_PREFIX:$dormId:$normalizedPhone".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun encryptAccountPayload(
        roomKey: ByteArray,
        dormId: String,
        phoneHash: String,
        plaintextJson: String
    ): EncryptedBlob {
        requirePredictable(roomKey.size == AES_KEY_BYTES) { "寝室密钥长度异常" }
        val cleanDormId = dormId.trim()
        val cleanPhoneHash = phoneHash.trim().lowercase()
        requirePredictable(cleanDormId.isNotEmpty() && cleanPhoneHash.isNotEmpty()) { "加密载荷缺少必要绑定标识" }
        val iv = randomBytes(GCM_IV_BYTES)
        val aad = "$PAYLOAD_AAD_PREFIX:$cleanDormId:$cleanPhoneHash".toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(roomKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintextJson.toByteArray(Charsets.UTF_8))
        return EncryptedBlob(
            ivB64 = Base64.getEncoder().encodeToString(iv),
            ciphertextB64 = Base64.getEncoder().encodeToString(ciphertext)
        )
    }

    fun decryptAccountPayload(
        roomKey: ByteArray,
        dormId: String,
        phoneHash: String,
        ivB64: String,
        ciphertextB64: String
    ): String {
        requirePredictable(roomKey.size == AES_KEY_BYTES) { "寝室密钥长度异常" }
        val cleanDormId = dormId.trim()
        val cleanPhoneHash = phoneHash.trim().lowercase()
        requirePredictable(cleanDormId.isNotEmpty() && cleanPhoneHash.isNotEmpty()) { "解密载荷缺少必要绑定标识" }
        val iv = runCatching { Base64.getDecoder().decode(ivB64.trim()) }.getOrNull()
        requirePredictable(iv != null && iv.size == GCM_IV_BYTES) { "加密 IV 长度非法" }
        val ciphertext = runCatching { Base64.getDecoder().decode(ciphertextB64.trim()) }.getOrNull()
        requirePredictable(ciphertext != null && ciphertext.size >= 17) { "密文格式非法" }
        val aad = "$PAYLOAD_AAD_PREFIX:$cleanDormId:$cleanPhoneHash".toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(roomKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
    }

    fun sha256Hex(raw: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** 仅用于展示给室友核对身份的手机号脱敏格式（服务端不保存明文手机号）。 */
    fun maskPhoneNumber(phone: String): String {
        val trimmed = phone.trim()
        if (trimmed.length >= 7) {
            return "${trimmed.take(3)}****${trimmed.takeLast(4)}"
        }
        if (trimmed.length >= 4) {
            return "***${trimmed.takeLast(4)}"
        }
        return if (trimmed.isEmpty()) "未知号码" else "***"
    }

    private fun randomBytes(size: Int): ByteArray = ByteArray(size).also(secureRandom::nextBytes)
}
