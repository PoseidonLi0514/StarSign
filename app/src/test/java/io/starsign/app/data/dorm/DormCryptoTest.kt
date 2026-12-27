package io.starsign.app.data.dorm

import io.starsign.app.utilities.ChaoxingPredictableException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class DormCryptoTest {

    @Test
    fun `roomKey encodes as 43-char Base64URL without padding and round-trips`() {
        val roomKey = DormCrypto.generateRoomKey()
        assertEquals(32, roomKey.size)
        val encoded = DormCrypto.encodeRoomKey(roomKey)
        assertEquals(43, encoded.length)
        assertTrue(Regex("^[A-Za-z0-9_-]{43}$").matches(encoded))
        assertArrayEquals(roomKey, DormCrypto.decodeRoomKey(encoded))
    }

    @Test(expected = ChaoxingPredictableException::class)
    fun `decodeRoomKey rejects invalid key length`() {
        val shortKey = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16))
        DormCrypto.decodeRoomKey(shortKey)
    }

    @Test
    fun `computePhoneHash matches v2 HMAC-SHA256 wire specification`() {
        val roomKey = ByteArray(32) { it.toByte() }
        val dormId = "dorm_0123456789abcdef01234567"
        val phone = "13800138000"

        val actual = DormCrypto.computePhoneHash(roomKey, dormId, "  $phone  ")
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(roomKey, "HmacSHA256"))
        val expected = mac.doFinal("starsign-dorm-phone:v2:$dormId:$phone".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        assertEquals(64, actual.length)
        assertEquals(expected, actual)
        assertNotEquals(actual, DormCrypto.computePhoneHash(roomKey, "dorm_other_00000000000000", phone))
        assertNotEquals(actual, DormCrypto.computePhoneHash(roomKey, dormId, "13900139000"))
    }

    @Test
    fun `account payload encrypt and decrypt round-trips with random IV`() {
        val roomKey = DormCrypto.generateRoomKey()
        val dormId = DormCrypto.generateDormId()
        val phoneHash = DormCrypto.computePhoneHash(roomKey, dormId, "13812345678")
        val plain = """{"phoneNumber":"13812345678","encryptedPassword":"enc","userName":"张三"}"""

        val blob1 = DormCrypto.encryptAccountPayload(roomKey, dormId, phoneHash, plain)
        val blob2 = DormCrypto.encryptAccountPayload(roomKey, dormId, phoneHash, plain)

        assertNotEquals(blob1.ivB64, blob2.ivB64)
        assertEquals(12, Base64.getDecoder().decode(blob1.ivB64).size)
        assertEquals(
            plain,
            DormCrypto.decryptAccountPayload(roomKey, dormId, phoneHash, blob1.ivB64, blob1.ciphertextB64)
        )
    }

    @Test(expected = AEADBadTagException::class)
    fun `decrypt rejects cross-dorm AAD replay`() {
        val roomKey = DormCrypto.generateRoomKey()
        val dormA = "dorm_aaaaaaaaaaaaaaaaaaaaaaaa"
        val dormB = "dorm_bbbbbbbbbbbbbbbbbbbbbbbb"
        val phoneHash = DormCrypto.computePhoneHash(roomKey, dormA, "13812345678")
        val blob = DormCrypto.encryptAccountPayload(roomKey, dormA, phoneHash, """{"k":"v"}""")

        DormCrypto.decryptAccountPayload(roomKey, dormB, phoneHash, blob.ivB64, blob.ciphertextB64)
    }

    @Test(expected = AEADBadTagException::class)
    fun `decrypt rejects cross-phoneHash slot substitution`() {
        val roomKey = DormCrypto.generateRoomKey()
        val dormId = DormCrypto.generateDormId()
        val hashA = DormCrypto.computePhoneHash(roomKey, dormId, "13800000001")
        val hashB = DormCrypto.computePhoneHash(roomKey, dormId, "13800000002")
        val blob = DormCrypto.encryptAccountPayload(roomKey, dormId, hashA, """{"k":"v"}""")

        DormCrypto.decryptAccountPayload(roomKey, dormId, hashB, blob.ivB64, blob.ciphertextB64)
    }

    @Test
    fun `maskPhoneNumber and id generators follow expected format`() {
        assertEquals("138****5678", DormCrypto.maskPhoneNumber("13812345678"))
        assertEquals("***5678", DormCrypto.maskPhoneNumber("125678"))
        assertEquals("未知号码", DormCrypto.maskPhoneNumber("   "))
        assertTrue(DormCrypto.generateMemberId().startsWith("mem_"))
        assertTrue(DormCrypto.generateDormId().startsWith("dorm_"))
        assertTrue(DormCrypto.generateMemberIdentitySecret().length >= 32)
        assertTrue(DormCrypto.canDecodeRoomKey(DormCrypto.encodeRoomKey(DormCrypto.generateRoomKey())))
        assertFalse(DormCrypto.canDecodeRoomKey("not+valid/standard==b64"))
        assertFalse(DormCrypto.canDecodeRoomKey(""))
    }

    @Test(expected = io.starsign.app.utilities.ChaoxingPredictableException::class)
    fun `encrypt rejects blank phoneHash AAD binding`() {
        val roomKey = DormCrypto.generateRoomKey()
        DormCrypto.encryptAccountPayload(roomKey, "dorm_0123456789abcdef01234567", "   ", """{"k":"v"}""")
    }
}
