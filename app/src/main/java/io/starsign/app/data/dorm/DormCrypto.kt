package io.starsign.app.data.dorm

import io.starsign.app.utilities.requirePredictable
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 寝室端到端加密（E2EE）原语：
 * - 成员身份密钥：EC P-256（secp256r1）非对称密钥对，私钥仅留存在本机 DataStore；
 * - 寝室对称密钥：256-bit 随机 AES-GCM 密钥，仅在客户端生成并通过 ECDH + HKDF-SHA256 逐人信封分发；
 * - 账号池密文：AES-256-GCM + AAD（绑定 dormId / memberId / keyVersion 防跨寝室或跨版本重放）。
 */
internal object DormCrypto {
    private const val EC_CURVE = "secp256r1"
    private const val AES_KEY_BYTES = 32
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val HKDF_WRAP_SALT = "starsign-dorm-wrap-v1"
    private const val PAYLOAD_AAD_PREFIX = "starsign-dorm:v1"

    private val secureRandom = SecureRandom()

    private val p256ParameterSpec: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply {
            init(ECGenParameterSpec(EC_CURVE))
        }.getParameterSpec(ECParameterSpec::class.java)
    }

    data class EcKeyPairEncoded(
        val publicKeyB64: String,
        val privateKeyB64: String
    )

    data class EncryptedBlob(
        val ivB64: String,
        val ciphertextB64: String
    )

    data class WrappedKeyEnvelope(
        val ephemeralPublicKeyB64: String,
        val ivB64: String,
        val ciphertextB64: String
    )

    fun generateMemberIdentitySecret(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(32))

    fun generateMemberId(): String =
        "mem_${randomBytes(12).joinToString("") { "%02x".format(it) }}"

    fun generateRoomKey(): ByteArray = randomBytes(AES_KEY_BYTES)

    fun encodeRoomKey(roomKey: ByteArray): String {
        requirePredictable(roomKey.size == AES_KEY_BYTES) { "寝室密钥长度异常" }
        return Base64.getEncoder().encodeToString(roomKey)
    }

    fun decodeRoomKey(roomKeyB64: String): ByteArray {
        val decoded = runCatching { Base64.getDecoder().decode(roomKeyB64.trim()) }.getOrNull()
        requirePredictable(decoded != null) { "寝室密钥解码失败" }
        requirePredictable(decoded.size == AES_KEY_BYTES) { "寝室密钥长度异常" }
        return decoded
    }

    fun generateEcKeyPair(): EcKeyPairEncoded {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(EC_CURVE), secureRandom)
        val keyPair = generator.generateKeyPair()
        return EcKeyPairEncoded(
            publicKeyB64 = Base64.getEncoder().encodeToString(keyPair.public.encoded),
            privateKeyB64 = Base64.getEncoder().encodeToString(keyPair.private.encoded)
        )
    }

    /** 使用接收方 P-256 公钥将寝室对称密钥加密打包为一次性密钥信封。 */
    fun wrapRoomKeyForRecipient(
        roomKey: ByteArray,
        recipientPublicKeyB64: String,
        dormId: String,
        recipientMemberId: String,
        keyVersion: Int
    ): WrappedKeyEnvelope {
        requirePredictable(roomKey.size == AES_KEY_BYTES) { "寝室密钥长度异常" }
        val recipientPublicKey = decodePublicKey(recipientPublicKeyB64)
        val ephGenerator = KeyPairGenerator.getInstance("EC")
        ephGenerator.initialize(ECGenParameterSpec(EC_CURVE), secureRandom)
        val ephemeralPair = ephGenerator.generateKeyPair()

        val sharedSecret = deriveEcdhSecret(ephemeralPair.private, recipientPublicKey)
        val contextInfo = "$dormId:$recipientMemberId:$keyVersion"
        val wrapKey = hkdfSha256(
            ikm = sharedSecret,
            salt = HKDF_WRAP_SALT.toByteArray(Charsets.UTF_8),
            info = contextInfo.toByteArray(Charsets.UTF_8),
            outputLength = AES_KEY_BYTES
        )
        val encrypted = aesGcmEncrypt(
            key = wrapKey,
            plaintext = roomKey,
            aad = contextInfo.toByteArray(Charsets.UTF_8)
        )
        return WrappedKeyEnvelope(
            ephemeralPublicKeyB64 = Base64.getEncoder().encodeToString(ephemeralPair.public.encoded),
            ivB64 = encrypted.ivB64,
            ciphertextB64 = encrypted.ciphertextB64
        )
    }

    /** 使用本机 P-256 私钥解包服务端下发的寝室密钥信封。 */
    fun unwrapRoomKey(
        envelope: WrappedKeyEnvelope,
        recipientPrivateKeyB64: String,
        dormId: String,
        recipientMemberId: String,
        keyVersion: Int
    ): ByteArray {
        val myPrivateKey = decodePrivateKey(recipientPrivateKeyB64)
        val ephemeralPublicKey = decodePublicKey(envelope.ephemeralPublicKeyB64)
        val sharedSecret = deriveEcdhSecret(myPrivateKey, ephemeralPublicKey)
        val contextInfo = "$dormId:$recipientMemberId:$keyVersion"
        val wrapKey = hkdfSha256(
            ikm = sharedSecret,
            salt = HKDF_WRAP_SALT.toByteArray(Charsets.UTF_8),
            info = contextInfo.toByteArray(Charsets.UTF_8),
            outputLength = AES_KEY_BYTES
        )
        val roomKey = aesGcmDecrypt(
            key = wrapKey,
            ivB64 = envelope.ivB64,
            ciphertextB64 = envelope.ciphertextB64,
            aad = contextInfo.toByteArray(Charsets.UTF_8)
        )
        requirePredictable(roomKey.size == AES_KEY_BYTES) { "解包后的寝室密钥长度异常" }
        return roomKey
    }

    fun encryptPayload(
        roomKey: ByteArray,
        plaintextJson: String,
        dormId: String,
        memberId: String,
        keyVersion: Int
    ): EncryptedBlob {
        val aad = "$PAYLOAD_AAD_PREFIX:$dormId:$memberId:$keyVersion".toByteArray(Charsets.UTF_8)
        return aesGcmEncrypt(
            key = roomKey,
            plaintext = plaintextJson.toByteArray(Charsets.UTF_8),
            aad = aad
        )
    }

    fun decryptPayload(
        roomKey: ByteArray,
        ivB64: String,
        ciphertextB64: String,
        dormId: String,
        memberId: String,
        keyVersion: Int
    ): String {
        val aad = "$PAYLOAD_AAD_PREFIX:$dormId:$memberId:$keyVersion".toByteArray(Charsets.UTF_8)
        return aesGcmDecrypt(
            key = roomKey,
            ivB64 = ivB64,
            ciphertextB64 = ciphertextB64,
            aad = aad
        ).toString(Charsets.UTF_8)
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

    private fun decodePublicKey(publicKeyB64: String): PublicKey {
        val bytes = runCatching { Base64.getDecoder().decode(publicKeyB64.trim()) }.getOrNull()
        requirePredictable(bytes != null && bytes.isNotEmpty()) { "成员公钥 Base64 解码失败" }
        val publicKey = runCatching {
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
        }.getOrNull()
        val ecKey = publicKey as? ECPublicKey
        requirePredictable(ecKey != null && isSecp256r1Spec(ecKey.params) && ecKey.w != ECPoint.POINT_INFINITY) {
            "成员公钥不是合法的 P-256（secp256r1）公钥"
        }
        return ecKey
    }

    private fun isSecp256r1Spec(params: ECParameterSpec): Boolean {
        val expected = p256ParameterSpec
        return params.curve == expected.curve &&
            params.generator == expected.generator &&
            params.order == expected.order &&
            params.cofactor == expected.cofactor
    }

    private fun decodePrivateKey(privateKeyB64: String): PrivateKey {
        val bytes = runCatching { Base64.getDecoder().decode(privateKeyB64.trim()) }.getOrNull()
        requirePredictable(bytes != null && bytes.isNotEmpty()) { "本地私钥解码失败" }
        val privateKey = runCatching {
            KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes))
        }.getOrNull()
        requirePredictable(privateKey != null) { "本地私钥格式异常" }
        return privateKey
    }

    private fun deriveEcdhSecret(privateKey: PrivateKey, publicKey: PublicKey): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(publicKey, true)
        return agreement.generateSecret()
    }

    private fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        outputLength: Int
    ): ByteArray {
        val extractMac = Mac.getInstance("HmacSHA256")
        extractMac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = extractMac.doFinal(ikm)

        val expandMac = Mac.getInstance("HmacSHA256")
        expandMac.init(SecretKeySpec(prk, "HmacSHA256"))
        val result = ByteArray(outputLength)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < outputLength) {
            expandMac.reset()
            expandMac.update(previous)
            expandMac.update(info)
            expandMac.update(counter.toByte())
            previous = expandMac.doFinal()
            val copyLen = minOf(previous.size, outputLength - offset)
            System.arraycopy(previous, 0, result, offset, copyLen)
            offset += copyLen
            counter++
        }
        return result
    }

    private fun aesGcmEncrypt(
        key: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray
    ): EncryptedBlob {
        val iv = randomBytes(GCM_IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        return EncryptedBlob(
            ivB64 = Base64.getEncoder().encodeToString(iv),
            ciphertextB64 = Base64.getEncoder().encodeToString(ciphertext)
        )
    }

    private fun aesGcmDecrypt(
        key: ByteArray,
        ivB64: String,
        ciphertextB64: String,
        aad: ByteArray
    ): ByteArray {
        val iv = Base64.getDecoder().decode(ivB64.trim())
        requirePredictable(iv.size == GCM_IV_BYTES) { "加密 IV 长度非法" }
        val ciphertext = Base64.getDecoder().decode(ciphertextB64.trim())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }
}
