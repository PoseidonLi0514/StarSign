package io.starsign.app.data.dorm

import io.starsign.app.utilities.ChaoxingPredictableException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import javax.crypto.AEADBadTagException

class DormCryptoTest {

    @Test
    fun `ecdh envelope wrap and unwrap recovers exact room key and matches server wire format`() {
        val alice = DormCrypto.generateEcKeyPair()
        val roomKey = DormCrypto.generateRoomKey()

        // 验证客户端生成的 P-256 公钥严格符合服务端 91 字节未压缩 SPKI DER 前缀协议
        val pubBytes = Base64.getDecoder().decode(alice.publicKeyB64)
        val expectedPrefixHex = "3059301306072a8648ce3d020106082a8648ce3d03010703420004"
        assertEquals(91, pubBytes.size)
        assertEquals(expectedPrefixHex, pubBytes.take(27).joinToString("") { "%02x".format(it) })

        val envelope = DormCrypto.wrapRoomKeyForRecipient(
            roomKey = roomKey,
            recipientPublicKeyB64 = alice.publicKeyB64,
            dormId = "dorm_abc123",
            recipientMemberId = "mem_alice",
            keyVersion = 1
        )

        // 验证信封字段字节长度严格匹配服务端校验（91B SPKI / 12B IV / 48B AES-256-GCM 密文）
        assertEquals(91, Base64.getDecoder().decode(envelope.ephemeralPublicKeyB64).size)
        assertEquals(12, Base64.getDecoder().decode(envelope.ivB64).size)
        assertEquals(48, Base64.getDecoder().decode(envelope.ciphertextB64).size)

        val recovered = DormCrypto.unwrapRoomKey(
            envelope = envelope,
            recipientPrivateKeyB64 = alice.privateKeyB64,
            dormId = "dorm_abc123",
            recipientMemberId = "mem_alice",
            keyVersion = 1
        )
        assertArrayEquals(roomKey, recovered)
    }

    @Test
    fun `unwrap fails for wrong recipient private key or tampered aad context`() {
        val alice = DormCrypto.generateEcKeyPair()
        val bob = DormCrypto.generateEcKeyPair()
        val roomKey = DormCrypto.generateRoomKey()

        val envelope = DormCrypto.wrapRoomKeyForRecipient(
            roomKey = roomKey,
            recipientPublicKeyB64 = alice.publicKeyB64,
            dormId = "dorm_1",
            recipientMemberId = "mem_alice",
            keyVersion = 1
        )

        val wrongKeyResult = runCatching {
            DormCrypto.unwrapRoomKey(
                envelope = envelope,
                recipientPrivateKeyB64 = bob.privateKeyB64,
                dormId = "dorm_1",
                recipientMemberId = "mem_alice",
                keyVersion = 1
            )
        }
        assertTrue(wrongKeyResult.isFailure)

        val wrongVersionResult = runCatching {
            DormCrypto.unwrapRoomKey(
                envelope = envelope,
                recipientPrivateKeyB64 = alice.privateKeyB64,
                dormId = "dorm_1",
                recipientMemberId = "mem_alice",
                keyVersion = 2
            )
        }
        assertTrue(wrongVersionResult.exceptionOrNull() is AEADBadTagException)
    }

    @Test
    fun `decodeRoomKey and wrapRoomKey reject invalid inputs with ChaoxingPredictableException`() {
        val badBase64 = runCatching { DormCrypto.decodeRoomKey("!!!invalid_b64!!!") }
        assertTrue(badBase64.exceptionOrNull() is ChaoxingPredictableException)

        val wrongLen = runCatching {
            DormCrypto.decodeRoomKey(Base64.getEncoder().encodeToString(ByteArray(16)))
        }
        assertTrue(wrongLen.exceptionOrNull() is ChaoxingPredictableException)

        // 非 secp256r1 曲线（如 secp384r1）公钥必须被拒绝
        val p384Gen = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp384r1"))
        }
        val p384PubB64 = Base64.getEncoder().encodeToString(p384Gen.generateKeyPair().public.encoded)
        val wrongCurve = runCatching {
            DormCrypto.wrapRoomKeyForRecipient(
                roomKey = DormCrypto.generateRoomKey(),
                recipientPublicKeyB64 = p384PubB64,
                dormId = "dorm_1",
                recipientMemberId = "mem_1",
                keyVersion = 1
            )
        }
        assertTrue(wrongCurve.exceptionOrNull() is ChaoxingPredictableException)
    }

    @Test
    fun `payload encrypt and decrypt round trip and reject cross-member replay`() {
        val roomKey = DormCrypto.generateRoomKey()
        val plaintext = """{"phoneNumber":"13800138000","encryptedPassword":"abc","userName":"张三"}"""

        val blob = DormCrypto.encryptPayload(
            roomKey = roomKey,
            plaintextJson = plaintext,
            dormId = "dorm_302",
            memberId = "mem_1",
            keyVersion = 3
        )
        assertNotEquals(plaintext, blob.ciphertextB64)
        assertEquals(12, Base64.getDecoder().decode(blob.ivB64).size)
        assertTrue(Base64.getDecoder().decode(blob.ciphertextB64).size >= 17)

        val decrypted = DormCrypto.decryptPayload(
            roomKey = roomKey,
            ivB64 = blob.ivB64,
            ciphertextB64 = blob.ciphertextB64,
            dormId = "dorm_302",
            memberId = "mem_1",
            keyVersion = 3
        )
        assertEquals(plaintext, decrypted)

        val replayResult = runCatching {
            DormCrypto.decryptPayload(
                roomKey = roomKey,
                ivB64 = blob.ivB64,
                ciphertextB64 = blob.ciphertextB64,
                dormId = "dorm_302",
                memberId = "mem_2",
                keyVersion = 3
            )
        }
        assertTrue(replayResult.exceptionOrNull() is AEADBadTagException)

        val badIvLen = runCatching {
            DormCrypto.decryptPayload(
                roomKey = roomKey,
                ivB64 = Base64.getEncoder().encodeToString(ByteArray(8)),
                ciphertextB64 = blob.ciphertextB64,
                dormId = "dorm_302",
                memberId = "mem_1",
                keyVersion = 3
            )
        }
        assertTrue(badIvLen.exceptionOrNull() is ChaoxingPredictableException)
    }

    @Test
    fun `mask phone number hides middle digits`() {
        assertEquals("138****5678", DormCrypto.maskPhoneNumber("13812345678"))
        assertEquals("***9999", DormCrypto.maskPhoneNumber("9999"))
        assertEquals("未知号码", DormCrypto.maskPhoneNumber(""))
    }
}
