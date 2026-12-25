package io.starsign.app.data.dorm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException

class DormCryptoTest {

    @Test
    fun `ecdh envelope wrap and unwrap recovers exact room key`() {
        val alice = DormCrypto.generateEcKeyPair()
        val roomKey = DormCrypto.generateRoomKey()

        val envelope = DormCrypto.wrapRoomKeyForRecipient(
            roomKey = roomKey,
            recipientPublicKeyB64 = alice.publicKeyB64,
            dormId = "dorm_abc123",
            recipientMemberId = "mem_alice",
            keyVersion = 1
        )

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
    }

    @Test
    fun `mask phone number hides middle digits`() {
        assertEquals("138****5678", DormCrypto.maskPhoneNumber("13812345678"))
        assertEquals("***9999", DormCrypto.maskPhoneNumber("9999"))
        assertEquals("未知号码", DormCrypto.maskPhoneNumber(""))
    }
}
