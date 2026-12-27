package io.starsign.app.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class DeviceCodeAndOaidLogicTest {

    @Test
    fun encryptAndDecryptMatchCapturedReverseEngineeredVectors() {
        // 1. 16 字节小米真机 OAID
        assertEquals(
            "mOW8MOt4Ewb+gVfX0OZbtMo+3W2FKfGichnoLiFd2iU=",
            ChaoxingDeviceInfoHelper.encryptDeviceCode("f770663f1f22c33a")
        )
        assertEquals(
            "f770663f1f22c33a",
            ChaoxingDeviceInfoHelper.decryptDeviceCode("mOW8MOt4Ewb+gVfX0OZbtMo+3W2FKfGichnoLiFd2iU=")
        )

        // 2. 32 字节官方回退 UUID（bl.b.d()）
        val fallback32Cipher = ChaoxingDeviceInfoHelper.encryptDeviceCode("d53f1d9cc99e42f0acb095e538b56524")
        assertEquals(
            "A1vzHaQSJJn8JqjXf2WDjFW1NyxSBN7eJwsSriYKaYTKPt1thSnxonIZ6C4hXdol",
            fallback32Cipher
        )
        assertEquals(
            "d53f1d9cc99e42f0acb095e538b56524",
            ChaoxingDeviceInfoHelper.decryptDeviceCode(fallback32Cipher)
        )

        // 32 字节整块 PKCS5Padding 尾部 16 字节密文特征核验
        val fallback32Raw = Base64.getDecoder().decode(fallback32Cipher)
        val tailHex = fallback32Raw.copyOfRange(32, 48).joinToString("") { "%02x".format(it) }
        assertEquals("ca3edd6d8529f1a27219e82e215dda25", tailHex)

        // 3. 36 字节标准带连字符 UUID（部分厂商 36 位 OAID）
        assertEquals(
            "LspQc2CHLrvjrkvHRxyQ8raDm+hgA0b7ClBFX+39a5EEBG9G/aKoUZM5viFWzyh0",
            ChaoxingDeviceInfoHelper.encryptDeviceCode("dfeb1639-fc7b-4e81-8cd4-8cc3d4e309a4")
        )
        assertEquals(
            "dfeb1639-fc7b-4e81-8cd4-8cc3d4e309a4",
            ChaoxingDeviceInfoHelper.decryptDeviceCode("LspQc2CHLrvjrkvHRxyQ8raDm+hgA0b7ClBFX+39a5EEBG9G/aKoUZM5viFWzyh0")
        )
    }

    @Test
    fun randomizedDeviceCodeMatchesOfficial32ByteDashlessUuidFallback() {
        val deviceCode = ChaoxingDeviceInfoHelper.randomizedDeviceCode()
        assertEquals(64, deviceCode.length)
        assertFalse(ChaoxingDeviceInfoHelper.isLegacyRandomizedDeviceCode(deviceCode))

        val plain = ChaoxingDeviceInfoHelper.decryptDeviceCode(deviceCode)
        assertTrue(plain != null && Regex("^[0-9a-f]{32}$").matches(plain))
    }

    @Test
    fun oaidValidatorRejectsZeroEmptyPlaceholdersAndLimited() {
        assertTrue(OaidValidator.isInvalidZeroOaid("0"))
        assertTrue(OaidValidator.isInvalidZeroOaid("00000000"))
        assertTrue(OaidValidator.isInvalidZeroOaid("0000000000000000"))
        assertTrue(OaidValidator.isInvalidZeroOaid("00000000-0000-0000-0000-000000000000"))
        assertTrue(OaidValidator.isInvalidZeroOaid("0".repeat(64)))
        assertFalse(OaidValidator.isInvalidZeroOaid("f770663f1f22c33a"))
        assertFalse(OaidValidator.isInvalidZeroOaid("dfeb1639-fc7b-4e81-8cd4-8cc3d4e309a4"))

        assertTrue(OaidValidator.parseTrackLimitFlag("true"))
        assertTrue(OaidValidator.parseTrackLimitFlag("TRUE"))
        assertTrue(OaidValidator.parseTrackLimitFlag("1"))
        assertFalse(OaidValidator.parseTrackLimitFlag("false"))
        assertFalse(OaidValidator.parseTrackLimitFlag("0"))
        assertFalse(OaidValidator.parseTrackLimitFlag(null))

        assertEquals(
            LocalOaidStatus.ZERO_OR_LIMITED,
            OaidValidator.evaluateRawOaid("", provider = "xiaomi").status
        )
        assertEquals(
            LocalOaidStatus.ZERO_OR_LIMITED,
            OaidValidator.evaluateRawOaid("00000000-0000-0000-0000-000000000000", provider = "honor").status
        )
        assertEquals(
            LocalOaidStatus.ZERO_OR_LIMITED,
            OaidValidator.evaluateRawOaid("null", provider = "xiaomi").status
        )
        assertEquals(
            LocalOaidStatus.ZERO_OR_LIMITED,
            OaidValidator.evaluateRawOaid("UNKNOWN", provider = "oppo_oplus").status
        )
        assertEquals(
            LocalOaidStatus.ZERO_OR_LIMITED,
            OaidValidator.evaluateRawOaid("f770663f1f22c33a", isTrackLimited = true, provider = "huawei").status
        )

        val ok = OaidValidator.evaluateRawOaid("  f770663f1f22c33a  ", provider = "xiaomi")
        assertEquals(LocalOaidStatus.OK, ok.status)
        assertTrue(ok.isAvailable)
        assertEquals("f770663f1f22c33a", ok.oaid)
        assertEquals(16, ok.oaidLength)
    }

    @Test
    fun resolveLocalDecisionUpgradesOldRandomCodeToRealOaid() {
        val oldRandomCode = ChaoxingDeviceInfoHelper.encryptDeviceCode("dfeb1639-fc7b-4e81-8cd4-8cc3d4e309a4")
        val realOaid = LocalOaidResult(
            status = LocalOaidStatus.OK,
            oaid = "f770663f1f22c33a",
            provider = "xiaomi"
        )

        val decision = ChaoxingDeviceInfoHelper.resolveLocalDeviceCodeDecision(
            storedDeviceCode = oldRandomCode,
            isStoredNotRandomized = false,
            isStoredDuplicatedBefore = false,
            storedUniqueId = "d53f1d9cc99e42f0acb095e538b56524",
            oaidResult = realOaid,
            occupiedDeviceCodes = emptySet()
        )

        assertEquals("mOW8MOt4Ewb+gVfX0OZbtMo+3W2FKfGichnoLiFd2iU=", decision.deviceCode)
        assertTrue(decision.isNotRandomizedDeviceCode)
        assertEquals(ChaoxingDeviceInfoHelper.DeviceCodeSource.UPGRADED_TO_OAID, decision.source)
        assertTrue(decision.shouldWrite)
        assertTrue(decision.shouldClearDuplicatedFlag)
    }

    @Test
    fun resolveLocalDecisionKeepsExistingCodeWhenNoOaidAvailable() {
        val existingCode = ChaoxingDeviceInfoHelper.encryptDeviceCode("dfeb1639-fc7b-4e81-8cd4-8cc3d4e309a4")
        val unsupported = LocalOaidResult(
            status = LocalOaidStatus.UNSUPPORTED,
            provider = "none"
        )

        val decision = ChaoxingDeviceInfoHelper.resolveLocalDeviceCodeDecision(
            storedDeviceCode = existingCode,
            isStoredNotRandomized = false,
            isStoredDuplicatedBefore = false,
            storedUniqueId = "d53f1d9cc99e42f0acb095e538b56524",
            oaidResult = unsupported,
            occupiedDeviceCodes = emptySet()
        )

        assertEquals(existingCode, decision.deviceCode)
        assertFalse(decision.shouldWrite)
        assertEquals(ChaoxingDeviceInfoHelper.DeviceCodeSource.FALLBACK_CACHED, decision.source)
    }

    @Test
    fun resolveLocalDecisionUses32ByteUniqueIdOnFreshInstallWithoutOaid() {
        val uniqueId = "d53f1d9cc99e42f0acb095e538b56524"
        val unsupported = LocalOaidResult(status = LocalOaidStatus.UNSUPPORTED, provider = "none")

        val decision = ChaoxingDeviceInfoHelper.resolveLocalDeviceCodeDecision(
            storedDeviceCode = "",
            isStoredNotRandomized = false,
            isStoredDuplicatedBefore = false,
            storedUniqueId = uniqueId,
            oaidResult = unsupported,
            occupiedDeviceCodes = emptySet()
        )

        assertEquals(
            "A1vzHaQSJJn8JqjXf2WDjFW1NyxSBN7eJwsSriYKaYTKPt1thSnxonIZ6C4hXdol",
            decision.deviceCode
        )
        assertFalse(decision.isNotRandomizedDeviceCode)
        assertTrue(decision.shouldWrite)
        assertEquals(ChaoxingDeviceInfoHelper.DeviceCodeSource.FALLBACK_UNIQUE_ID, decision.source)
    }

    @Test
    fun resolveLocalDecisionAvoidsCollisionWithOtherLocalUser() {
        val oaidCode = ChaoxingDeviceInfoHelper.encryptDeviceCode("f770663f1f22c33a")
        val realOaid = LocalOaidResult(
            status = LocalOaidStatus.OK,
            oaid = "f770663f1f22c33a",
            provider = "xiaomi"
        )

        val decision = ChaoxingDeviceInfoHelper.resolveLocalDeviceCodeDecision(
            storedDeviceCode = "",
            isStoredNotRandomized = false,
            isStoredDuplicatedBefore = false,
            storedUniqueId = "d53f1d9cc99e42f0acb095e538b56524",
            oaidResult = realOaid,
            occupiedDeviceCodes = setOf(oaidCode)
        )

        assertNotEquals(oaidCode, decision.deviceCode)
        assertFalse(decision.isNotRandomizedDeviceCode)
        assertTrue(decision.shouldWrite)
        assertEquals(ChaoxingDeviceInfoHelper.DeviceCodeSource.OAID_COLLIDED_FALLBACK, decision.source)
    }

    @Test
    fun resolveLocalDecisionReplacesLegacyDuplicatedSha256Code() {
        val half = ByteArray(32) { it.toByte() }
        val legacyCode = Base64.getEncoder().encodeToString(half + half)
        assertTrue(ChaoxingDeviceInfoHelper.isLegacyRandomizedDeviceCode(legacyCode))

        val decision = ChaoxingDeviceInfoHelper.resolveLocalDeviceCodeDecision(
            storedDeviceCode = legacyCode,
            isStoredNotRandomized = false,
            isStoredDuplicatedBefore = false,
            storedUniqueId = "d53f1d9cc99e42f0acb095e538b56524",
            oaidResult = LocalOaidResult(status = LocalOaidStatus.UNSUPPORTED),
            occupiedDeviceCodes = emptySet()
        )

        assertEquals(
            "A1vzHaQSJJn8JqjXf2WDjFW1NyxSBN7eJwsSriYKaYTKPt1thSnxonIZ6C4hXdol",
            decision.deviceCode
        )
        assertTrue(decision.shouldWrite)
        assertEquals(ChaoxingDeviceInfoHelper.DeviceCodeSource.FALLBACK_UNIQUE_ID, decision.source)
    }

    @Test
    fun resolveLocalDecisionRespectsDuplicatedSignFlagUntilManualRefresh() {
        val fallbackCode = ChaoxingDeviceInfoHelper.encryptDeviceCode("d53f1d9cc99e42f0acb095e538b56524")
        val realOaid = LocalOaidResult(
            status = LocalOaidStatus.OK,
            oaid = "f770663f1f22c33a",
            provider = "xiaomi"
        )

        val autoDecision = ChaoxingDeviceInfoHelper.resolveLocalDeviceCodeDecision(
            storedDeviceCode = fallbackCode,
            isStoredNotRandomized = false,
            isStoredDuplicatedBefore = true,
            storedUniqueId = "d53f1d9cc99e42f0acb095e538b56524",
            oaidResult = realOaid,
            occupiedDeviceCodes = emptySet(),
            isForceUpgradeOaid = false
        )
        assertEquals(fallbackCode, autoDecision.deviceCode)
        assertFalse(autoDecision.isNotRandomizedDeviceCode)
        assertEquals(ChaoxingDeviceInfoHelper.DeviceCodeSource.FALLBACK_CACHED, autoDecision.source)
        assertFalse(autoDecision.shouldWrite)

        val manualDecision = ChaoxingDeviceInfoHelper.resolveLocalDeviceCodeDecision(
            storedDeviceCode = fallbackCode,
            isStoredNotRandomized = false,
            isStoredDuplicatedBefore = true,
            storedUniqueId = "d53f1d9cc99e42f0acb095e538b56524",
            oaidResult = realOaid,
            occupiedDeviceCodes = emptySet(),
            isForceUpgradeOaid = true
        )
        assertEquals("mOW8MOt4Ewb+gVfX0OZbtMo+3W2FKfGichnoLiFd2iU=", manualDecision.deviceCode)
        assertTrue(manualDecision.isNotRandomizedDeviceCode)
        assertEquals(ChaoxingDeviceInfoHelper.DeviceCodeSource.UPGRADED_TO_OAID, manualDecision.source)
        assertTrue(manualDecision.shouldWrite)
        assertTrue(manualDecision.shouldClearDuplicatedFlag)
    }

    @Test
    fun resolveLocalDecisionReturnsCachedWhenAlreadyUsingRealOaid() {
        val oaidCode = ChaoxingDeviceInfoHelper.encryptDeviceCode("f770663f1f22c33a")
        val realOaid = LocalOaidResult(
            status = LocalOaidStatus.OK,
            oaid = "f770663f1f22c33a",
            provider = "xiaomi"
        )

        val decision = ChaoxingDeviceInfoHelper.resolveLocalDeviceCodeDecision(
            storedDeviceCode = oaidCode,
            isStoredNotRandomized = true,
            isStoredDuplicatedBefore = false,
            storedUniqueId = "d53f1d9cc99e42f0acb095e538b56524",
            oaidResult = realOaid,
            occupiedDeviceCodes = emptySet()
        )
        assertEquals(oaidCode, decision.deviceCode)
        assertTrue(decision.isNotRandomizedDeviceCode)
        assertEquals(ChaoxingDeviceInfoHelper.DeviceCodeSource.OAID_CACHED, decision.source)
        assertFalse(decision.shouldWrite)
    }

    @Test
    fun resolveLocalDecisionFallsBackToRandomWhenUniqueIdCodeAlsoCollides() {
        val uniqueId = "d53f1d9cc99e42f0acb095e538b56524"
        val uniqueIdCode = ChaoxingDeviceInfoHelper.encryptDeviceCode(uniqueId)

        val decision = ChaoxingDeviceInfoHelper.resolveLocalDeviceCodeDecision(
            storedDeviceCode = "",
            isStoredNotRandomized = false,
            isStoredDuplicatedBefore = false,
            storedUniqueId = uniqueId,
            oaidResult = LocalOaidResult(status = LocalOaidStatus.UNSUPPORTED),
            occupiedDeviceCodes = setOf(uniqueIdCode)
        )
        assertNotEquals(uniqueIdCode, decision.deviceCode)
        assertEquals(64, decision.deviceCode.length)
        assertFalse(decision.isNotRandomizedDeviceCode)
        assertTrue(decision.shouldWrite)
        assertEquals(ChaoxingDeviceInfoHelper.DeviceCodeSource.FALLBACK_RANDOM, decision.source)
    }

    @Test
    fun normalizeSharedDeviceCodeRestoresSpacesToPlusAndStripsLineBreaks() {
        assertEquals(
            "mOW8MOt4Ewb+gVfX0OZbtMo+3W2FKfGichnoLiFd2iU=",
            ChaoxingDeviceInfoHelper.normalizeSharedDeviceCode(" mOW8MOt4Ewb gVfX0OZbtMo 3W2FKfGichnoLiFd2iU= ")
        )
        assertEquals(
            "mOW8MOt4Ewb+gVfX0OZbtMo+3W2FKfGichnoLiFd2iU=",
            ChaoxingDeviceInfoHelper.normalizeSharedDeviceCode("mOW8MOt4Ewb gVfX0OZbtMo\r\n 3W2FKfGichnoLiFd2iU=\n")
        )
        assertNull(ChaoxingDeviceInfoHelper.normalizeSharedDeviceCode("   \r\n "))
        assertNull(ChaoxingDeviceInfoHelper.normalizeSharedDeviceCode(null))
    }
}
