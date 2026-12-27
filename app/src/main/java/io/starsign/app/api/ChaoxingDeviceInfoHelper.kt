/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.api

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.media.MediaDrm
import android.os.Build
import android.provider.Settings
import android.util.Base64
import com.alibaba.fastjson2.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.logging.DiagnosticLogger
import io.starsign.app.utilities.UaHeaderDebugLogger
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.requirePredictable
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64 as JavaBase64
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

object ChaoxingDeviceInfoHelper {
    private const val DEVICE_INFO_PUBLIC_KEY =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQC79d8Ot0hCbxxSISC6x8SCwTBspFSzlLKHJUYqoFNu1TSRaw4hEYkOnvEaL1VyoxV6HXcDrzwYvaFZaZaPQPFnfCHZy5dQwxcmifgSHqS+oKXw40Ys4cVIqnU5d90S7EWSRdBglX489jlqVaNcQSkDx2TYmC+DbAq9FV/BU09ISQIDAQAB"
    private const val RSA_PLAIN_BLOCK_SIZE = 117
    private const val DEVICE_FLAG_INFO_KEY = "QrCbNY@MuK1X8HGw"
    private val INVALID_DEVICE_MODELS =
        setOf("unknown", "android", "null", "none", "n/a", "generic", "sdk", "emulator")

    enum class DeviceCodeSource(val wireName: String) {
        /** 首次直接由真机 OAID 加密生成。 */
        OAID_FRESH("oaid_fresh"),

        /** 已是当前真机 OAID 对应设备码，沿用缓存。 */
        OAID_CACHED("oaid_cached"),

        /** 由旧随机/变更前设备码自动升级为当前真机 OAID 加密设备码。 */
        UPGRADED_TO_OAID("upgraded_to_oaid"),

        /** 真机 OAID 与本地其他已存代签账号冲突，为防止同机重复签到已回退。 */
        OAID_COLLIDED_FALLBACK("oaid_collided_fallback"),

        /** 未获取到真机 OAID（或此前命中重复签到），保留现有可用持久化设备码避免无意义换码。 */
        FALLBACK_CACHED("fallback_cached"),

        /** 未获取到真机 OAID，按官方 bl.b.d() 规范以 32 位无连字符 uniqueId 加密生成。 */
        FALLBACK_UNIQUE_ID("fallback_unique_id"),

        /** uniqueId 设备码与本地已有账号冲突时，回退至独立随机 32 位无连字符 UUID 加密生成。 */
        FALLBACK_RANDOM("fallback_random")
    }

    internal data class LocalDeviceCodeDecision(
        val deviceCode: String,
        val isNotRandomizedDeviceCode: Boolean,
        val source: DeviceCodeSource,
        val shouldWrite: Boolean,
        val shouldClearDuplicatedFlag: Boolean
    )

    data class LocalDeviceCodeResolution(
        val oaidResult: LocalOaidResult,
        val source: DeviceCodeSource,
        val isNotRandomizedDeviceCode: Boolean,
        val isUpgraded: Boolean
    )

    private val _latestLocalDeviceCodeResolution = MutableStateFlow<LocalDeviceCodeResolution?>(null)
    val latestLocalDeviceCodeResolution: StateFlow<LocalDeviceCodeResolution?> =
        _latestLocalDeviceCodeResolution.asStateFlow()

    @Volatile
    private var lastReportedOaidLogKey: String? = null
    private const val UA_SCHILD_SALT = $$"ipL$TkeiEmfy1gTXb2XHrdLN0a@7c^vu"
    private const val UA_CHANNEL_KALIMDOR = "@Kalimdor"
    private const val UA_CHANNEL_AZEROTH = "@Azeroth"
    private val UA_DEVICE_SEGMENT = Regex("\\(device:[^)]*\\)")
    private val UA_BUILD_MODEL_SEGMENT = Regex("(Android [^;)]*;\\s*)[^;)]*(\\s+Build/)")

    data class VirtualDeviceProfile(
        val brand: String,
        val model: String,
        val board: String,
        val hardware: String,
        val osVer: String,
        val buildId: String,
        val fingerprint: String,
        val cpuAr: String,
        val resolution: String,
        val dpi: String,
        val androidId: String,
        val mediaDrmId: String,
        val webViewChromeVersion: String,
    )

    fun buildEncryptedDeviceInfo(
        context: Context,
        virtualDeviceProfile: VirtualDeviceProfile? = null
    ): String =
        encryptByRsa(
            buildDeviceInfo(context, virtualDeviceProfile).toJSONString().toByteArray(Charsets.UTF_8)
        )

    fun decryptClientId(clientId: String): JSONObject? =
        runCatching {
            val encrypted = Base64.decode(clientId, Base64.DEFAULT)
            val publicKey = KeyFactory.getInstance("RSA")
                .generatePublic(
                    X509EncodedKeySpec(
                        Base64.decode(DEVICE_INFO_PUBLIC_KEY, Base64.DEFAULT)
                    )
                ) as RSAPublicKey
            val blockSize = (publicKey.modulus.bitLength() + 7) / 8
            val output = ByteArrayOutputStream()
            for (offset in encrypted.indices step blockSize) {
                val block = BigInteger(
                    1,
                    encrypted.copyOfRange(offset, offset + blockSize)
                ).modPow(publicKey.publicExponent, publicKey.modulus)
                    .toByteArray()
                    .toFixedBlock(blockSize)
                requirePredictable(block.size > 2 && block[0] == 0.toByte() && block[1] == 1.toByte())
                val separator = block.indexOf(0.toByte(), 2)
                requirePredictable(separator > 2)
                output.write(block, separator + 1, block.size - separator - 1)
            }
            JSONObject.parseObject(output.toString(Charsets.UTF_8.name()))
        }.getOrNull()

    @SuppressLint("GetInstance")
    internal fun encryptDeviceCode(plainUniqueId: String): String {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(DEVICE_FLAG_INFO_KEY.toByteArray(Charsets.UTF_8), "AES")
        )
        return JavaBase64.getEncoder().encodeToString(
            cipher.doFinal(plainUniqueId.toByteArray(Charsets.UTF_8))
        )
    }

    @SuppressLint("GetInstance")
    internal fun decryptDeviceCode(deviceCode: String): String? = runCatching {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(DEVICE_FLAG_INFO_KEY.toByteArray(Charsets.UTF_8), "AES")
        )
        val raw = JavaBase64.getMimeDecoder().decode(deviceCode)
        String(cipher.doFinal(raw), Charsets.UTF_8)
    }.getOrNull()

    /**
     * 规范化外部链接/二维码/寝室同步解析出的 deviceCode：
     * 清除意外折行换行符，并将经 URL query 解码变为空格的裸 `+` 还原为 `+`。
     */
    fun normalizeSharedDeviceCode(raw: String?): String? =
        raw?.replace("\r", "")
            ?.replace("\n", "")
            ?.trim()
            ?.replace(" ", "+")
            ?.takeIf { it.isNotEmpty() }

    /**
     * 当主账号因重复签到降级或退出登录时，清空内存中的本机 OAID/设备码解析快照，
     * 防止设置页继续展示已过期的“已采集真机 OAID”状态。
     */
    fun invalidateLocalDeviceCodeResolution() {
        _latestLocalDeviceCodeResolution.value = null
        lastReportedOaidLogKey = null
    }

    fun isLegacyRandomizedDeviceCode(deviceCode: String): Boolean {
        if (deviceCode.isEmpty()) return false
        val decoded = runCatching { JavaBase64.getMimeDecoder().decode(deviceCode) }.getOrNull()
            ?: return false
        return decoded.size == 64 &&
            decoded.copyOfRange(0, 32).contentEquals(decoded.copyOfRange(32, 64))
    }

    fun collectOccupiedDeviceCodes(
        dataStore: ChaoxingSignFakerDataStore,
        excludePhoneNumber: String? = null
    ): Set<String> = buildSet {
        val loginCode = dataStore.loginSession.deviceCode
        if (loginCode.isNotEmpty() && dataStore.loginSession.phoneNumber != excludePhoneNumber) {
            add(loginCode)
        }
        dataStore.otherUsersList.forEach { session ->
            if (session.deviceCode.isNotEmpty() && session.phoneNumber != excludePhoneNumber) {
                add(session.deviceCode)
            }
        }
    }

    fun isUsableDeviceCode(deviceCode: String, occupiedDeviceCodes: Set<String>): Boolean =
        deviceCode.isNotEmpty() &&
            !isLegacyRandomizedDeviceCode(deviceCode) &&
            deviceCode !in occupiedDeviceCodes

    fun generateUniqueDeviceCode(excludedDeviceCodes: Set<String>): String {
        var candidate = randomizedDeviceCode()
        while (candidate in excludedDeviceCodes) {
            candidate = randomizedDeviceCode()
        }
        return candidate
    }

    /**
     * 为无共享 `deviceCode` 的账号优先基于其持久化 32 位无连字符 `uniqueId`（对齐官方 `bl.b.d()`）生成设备码；
     * 若与本地已占用设备码冲突，则回退至新的随机 32 位无连字符 UUID 加密。
     */
    fun generateUniqueIdBasedDeviceCode(
        uniqueId: String,
        excludedDeviceCodes: Set<String>
    ): String {
        val trimmed = uniqueId.trim()
        if (trimmed.isNotEmpty() && !OaidValidator.isInvalidZeroOaid(trimmed)) {
            val candidate = encryptDeviceCode(trimmed)
            if (candidate !in excludedDeviceCodes) {
                return candidate
            }
        }
        return generateUniqueDeviceCode(excludedDeviceCodes)
    }

    /**
     * 纯逻辑决策：决定本机主账号 `deviceCode` 的生成、保留与向真机 OAID 升级策略。
     * - 采集到有效 OAID 且不与本地其他账号碰撞时，优先使用/自动升级为真机 OAID 加密值（若此前命中重复签到，仅在手动刷新时强制回切）；
     * - 未采集到有效 OAID（如模拟器/关闭系统广告标识符）时，若本地已有可用持久化设备码则保持原样不动，避免无意义换码与寝室重传；
     * - 新安装且无 OAID 时，严格按官方 `bl.b.d()` 规范加密 32 位无连字符 `uniqueId`。
     */
    internal fun resolveLocalDeviceCodeDecision(
        storedDeviceCode: String,
        isStoredNotRandomized: Boolean,
        isStoredDuplicatedBefore: Boolean,
        storedUniqueId: String,
        oaidResult: LocalOaidResult,
        occupiedDeviceCodes: Set<String>,
        isForceUpgradeOaid: Boolean = false
    ): LocalDeviceCodeDecision {
        val isStoredUsable = isUsableDeviceCode(storedDeviceCode, occupiedDeviceCodes)

        if (oaidResult.isAvailable) {
            val oaidDeviceCode = encryptDeviceCode(oaidResult.oaid)
            if (oaidDeviceCode !in occupiedDeviceCodes) {
                if (storedDeviceCode == oaidDeviceCode && isStoredNotRandomized && !isStoredDuplicatedBefore) {
                    return LocalDeviceCodeDecision(
                        deviceCode = storedDeviceCode,
                        isNotRandomizedDeviceCode = true,
                        source = DeviceCodeSource.OAID_CACHED,
                        shouldWrite = false,
                        shouldClearDuplicatedFlag = false
                    )
                }
                if (isStoredDuplicatedBefore && isStoredUsable && !isForceUpgradeOaid) {
                    return LocalDeviceCodeDecision(
                        deviceCode = storedDeviceCode,
                        isNotRandomizedDeviceCode = false,
                        source = DeviceCodeSource.FALLBACK_CACHED,
                        shouldWrite = false,
                        shouldClearDuplicatedFlag = false
                    )
                }
                val isUpgrade = storedDeviceCode.isNotEmpty() && storedDeviceCode != oaidDeviceCode
                return LocalDeviceCodeDecision(
                    deviceCode = oaidDeviceCode,
                    isNotRandomizedDeviceCode = true,
                    source = if (isUpgrade) DeviceCodeSource.UPGRADED_TO_OAID else DeviceCodeSource.OAID_FRESH,
                    shouldWrite = true,
                    shouldClearDuplicatedFlag = true
                )
            }

            // 真机 OAID 与本地其他已存代签账号冲突（例如曾同机导出多个号），保留或回退为不冲突设备码
            if (isStoredUsable) {
                return LocalDeviceCodeDecision(
                    deviceCode = storedDeviceCode,
                    isNotRandomizedDeviceCode = false,
                    source = DeviceCodeSource.OAID_COLLIDED_FALLBACK,
                    shouldWrite = isStoredNotRandomized,
                    shouldClearDuplicatedFlag = false
                )
            }
            val fallbackCode = generateUniqueIdBasedDeviceCode(storedUniqueId, occupiedDeviceCodes)
            return LocalDeviceCodeDecision(
                deviceCode = fallbackCode,
                isNotRandomizedDeviceCode = false,
                source = DeviceCodeSource.OAID_COLLIDED_FALLBACK,
                shouldWrite = true,
                shouldClearDuplicatedFlag = false
            )
        }

        // 未获取到真机 OAID：已有合法持久化设备码则原样保留，不破坏已有稳定性
        if (isStoredUsable) {
            return LocalDeviceCodeDecision(
                deviceCode = storedDeviceCode,
                isNotRandomizedDeviceCode = isStoredNotRandomized,
                source = DeviceCodeSource.FALLBACK_CACHED,
                shouldWrite = false,
                shouldClearDuplicatedFlag = false
            )
        }

        val trimmedUniqueId = storedUniqueId.trim()
        val uniqueIdCandidate = if (trimmedUniqueId.isNotEmpty() && !OaidValidator.isInvalidZeroOaid(trimmedUniqueId)) {
            encryptDeviceCode(trimmedUniqueId)
        } else {
            null
        }
        return if (uniqueIdCandidate != null && uniqueIdCandidate !in occupiedDeviceCodes) {
            LocalDeviceCodeDecision(
                deviceCode = uniqueIdCandidate,
                isNotRandomizedDeviceCode = false,
                source = DeviceCodeSource.FALLBACK_UNIQUE_ID,
                shouldWrite = true,
                shouldClearDuplicatedFlag = false
            )
        } else {
            LocalDeviceCodeDecision(
                deviceCode = generateUniqueDeviceCode(occupiedDeviceCodes),
                isNotRandomizedDeviceCode = false,
                source = DeviceCodeSource.FALLBACK_RANDOM,
                shouldWrite = true,
                shouldClearDuplicatedFlag = false
            )
        }
    }

    suspend fun getCachedLocalMachineDeviceCode(
        context: Context,
        forceRefreshOaid: Boolean = false
    ): String = resolveLocalMachineDeviceCodeInternal(
        context = context,
        forceRefreshOaid = forceRefreshOaid
    ).first

    /**
     * 设置页“重新检测 OAID”入口：绕过内存缓存重新探测系统 OAID，并在拿到真机 OAID 后立即更新本机设备码与内存客户端。
     */
    suspend fun refreshLocalMachineDeviceCode(context: Context): LocalDeviceCodeResolution =
        resolveLocalMachineDeviceCodeInternal(
            context = context,
            forceRefreshOaid = true
        ).second

    private suspend fun resolveLocalMachineDeviceCodeInternal(
        context: Context,
        forceRefreshOaid: Boolean
    ): Pair<String, LocalDeviceCodeResolution> {
        val oaidResult = LocalOaidReader.getOaid(context, forceRefresh = forceRefreshOaid)
        val generatedUniqueId = randomUniqueId()

        var finalDecision: LocalDeviceCodeDecision? = null
        val updatedStore = context.chaoxingDataStore.updateData { currentDataStore ->
            val currentLogin = currentDataStore.loginSession
            val currentPhone = currentLogin.phoneNumber
            val currentUniqueId = currentLogin.uniqueId.ifEmpty { generatedUniqueId }
            val currentOccupied = collectOccupiedDeviceCodes(
                currentDataStore,
                excludePhoneNumber = currentPhone.takeIf { it.isNotEmpty() }
            )
            val decision = resolveLocalDeviceCodeDecision(
                storedDeviceCode = currentLogin.deviceCode,
                isStoredNotRandomized = currentLogin.isNotRandomizedDeviceCode,
                isStoredDuplicatedBefore = currentLogin.isDeviceCodeDuplicatedSignBefore,
                storedUniqueId = currentUniqueId,
                oaidResult = oaidResult,
                occupiedDeviceCodes = currentOccupied,
                isForceUpgradeOaid = forceRefreshOaid
            )
            finalDecision = decision
            val shouldWriteUniqueId = currentPhone.isNotEmpty() && currentLogin.uniqueId.isEmpty()
            if (currentPhone.isEmpty() || (!decision.shouldWrite && !shouldWriteUniqueId)) {
                currentDataStore
            } else {
                val loginBuilder = currentLogin.toBuilder()
                if (decision.shouldWrite) {
                    loginBuilder
                        .setDeviceCode(decision.deviceCode)
                        .setIsNotRandomizedDeviceCode(decision.isNotRandomizedDeviceCode)
                    if (decision.shouldClearDuplicatedFlag) {
                        loginBuilder.setIsDeviceCodeDuplicatedSignBefore(false)
                    }
                }
                if (shouldWriteUniqueId) {
                    loginBuilder.setUniqueId(currentUniqueId)
                }
                currentDataStore.toBuilder()
                    .setLoginSession(loginBuilder.build())
                    .build()
            }
        }

        val decision = finalDecision ?: resolveLocalDeviceCodeDecision(
            storedDeviceCode = updatedStore.loginSession.deviceCode,
            isStoredNotRandomized = updatedStore.loginSession.isNotRandomizedDeviceCode,
            isStoredDuplicatedBefore = updatedStore.loginSession.isDeviceCodeDuplicatedSignBefore,
            storedUniqueId = updatedStore.loginSession.uniqueId.ifEmpty { generatedUniqueId },
            oaidResult = oaidResult,
            occupiedDeviceCodes = collectOccupiedDeviceCodes(
                updatedStore,
                excludePhoneNumber = updatedStore.loginSession.phoneNumber.takeIf { it.isNotEmpty() }
            ),
            isForceUpgradeOaid = forceRefreshOaid
        )

        val resolvedPhone = updatedStore.loginSession.phoneNumber
        val resolvedCode = updatedStore.loginSession.deviceCode.ifEmpty { decision.deviceCode }
        if (resolvedPhone.isNotEmpty() && resolvedCode.isNotEmpty()) {
            ChaoxingHttpClient.instance?.takeIf { it.phoneNumber == resolvedPhone }?.let { client ->
                client.deviceCode = resolvedCode
            }
            ChaoxingHttpClient.cloneInstance?.takeIf { it.phoneNumber == resolvedPhone }?.let { client ->
                client.deviceCode = resolvedCode
            }
        }

        val isUpgraded = decision.source == DeviceCodeSource.UPGRADED_TO_OAID
        val resolution = LocalDeviceCodeResolution(
            oaidResult = oaidResult,
            source = decision.source,
            isNotRandomizedDeviceCode = decision.isNotRandomizedDeviceCode,
            isUpgraded = isUpgraded
        )
        _latestLocalDeviceCodeResolution.value = resolution

        val logKey = "${oaidResult.status.wireName}|${oaidResult.provider}|${oaidResult.oaidLength}|${decision.source.wireName}"
        if (forceRefreshOaid || isUpgraded || logKey != lastReportedOaidLogKey) {
            lastReportedOaidLogKey = logKey
            DiagnosticLogger.logOaidStatus(
                oaidStatus = oaidResult.status.wireName,
                isOaidAvailable = oaidResult.isAvailable,
                provider = oaidResult.provider,
                oaidLength = oaidResult.oaidLength,
                deviceCodeSource = decision.source.wireName,
                isUpgraded = isUpgraded,
                errorSummary = oaidResult.errorSummary,
                isManualRefresh = forceRefreshOaid
            )
        }
        return resolvedCode to resolution
    }

    /**
     * 对齐学在西电无 OAID 回退分支 `bl.b.d()`：生成 32 位小写无连字符 UUID v4 后做 AES-128-ECB 加密。
     */
    fun randomizedDeviceCode(): String {
        var fallbackUniqueId = randomUniqueId()
        while (OaidValidator.isInvalidZeroOaid(fallbackUniqueId)) {
            fallbackUniqueId = randomUniqueId()
        }
        return encryptDeviceCode(fallbackUniqueId)
    }

    @SuppressLint("HardwareIds")
    private fun buildDeviceInfo(
        context: Context,
        virtualDeviceProfile: VirtualDeviceProfile? = null
    ): JSONObject {
        val clientInfo = ChaoxingClientConfig.current
        val packageInfo = runCatching {
            val packageInfoFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    clientInfo.packageName,
                    PackageManager.PackageInfoFlags.of(packageInfoFlags.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(
                    clientInfo.packageName,
                    packageInfoFlags
                )
            }
        }.getOrNull()
        val androidId = virtualDeviceProfile?.androidId ?: Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ANDROID_ID
        ).orEmpty()
        val fingerprint = virtualDeviceProfile?.fingerprint ?: Build.FINGERPRINT.orEmpty()
        val deviceUniqueId =
            sha256("${clientInfo.packageName}:$androidId:$fingerprint")
        val metrics = context.resources.displayMetrics
        val osVer = virtualDeviceProfile?.osVer ?: Build.VERSION.RELEASE.orEmpty()
        val brand = virtualDeviceProfile?.brand ?: Build.BRAND.orEmpty()
        val board = virtualDeviceProfile?.board ?: Build.BOARD.orEmpty()
        val hardware = virtualDeviceProfile?.hardware ?: Build.HARDWARE.orEmpty()
        val model = virtualDeviceProfile?.model ?: Build.MODEL.orEmpty()
        val appName = clientInfo.packageName
        val appVer = if (clientInfo.isCustom) {
            packageInfo?.versionName ?: clientInfo.appVersionName
        } else {
            clientInfo.appVersionName
        }
        val versionCode = if (clientInfo.isCustom) {
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo?.longVersionCode?.toString()
            } else {
                @Suppress("DEPRECATION")
                packageInfo?.versionCode?.toString()
            }) ?: clientInfo.clientVersionCode
        } else {
            clientInfo.clientVersionCode
        }
        val resolution = virtualDeviceProfile?.resolution ?: "${metrics.widthPixels}*${metrics.heightPixels}"
        val dpi = virtualDeviceProfile?.dpi ?: metrics.density.toString()
        UaHeaderDebugLogger.logDeviceInfoBuilt(
            isVirtual = virtualDeviceProfile != null,
            brand = brand,
            model = model,
            osVer = osVer,
            board = board,
            hardware = hardware,
            resolution = resolution,
            dpi = dpi,
            appName = appName,
            appVer = appVer,
            versionCode = versionCode,
            androidId = androidId,
            deviceUniqueId = deviceUniqueId
        )
        return JSONObject()
            .fluentPut("deviceUniqueId", deviceUniqueId)
            .fluentPut("cdid", deviceUniqueId)
            .fluentPut("device_id", deviceUniqueId)
            .fluentPut("android_id", androidId)
            .fluentPut("mediaDrmId", virtualDeviceProfile?.mediaDrmId ?: getMediaDrmId())
            .fluentPut("oaid", "")
            .fluentPut("platform", "android")
            .fluentPut("os_name", "android")
            .fluentPut("os_ver", osVer)
            .fluentPut("os_lang", Locale.getDefault().toLanguageTag())
            .fluentPut("brand", brand)
            .fluentPut("board", board)
            .fluentPut("hardware", hardware)
            .fluentPut("model", model)
            .fluentPut(
                "cpu_ar",
                virtualDeviceProfile?.cpuAr ?: Build.SUPPORTED_ABIS.joinToString(",")
            )
            .fluentPut("app_name", appName)
            .fluentPut("app_ver", appVer)
            .fluentPut("versionCode", versionCode)
            .fluentPut(
                "signatures",
                packageInfo?.let { getSignatureDigest(it) }
                    ?: "1e27068798b6697821abbeb44a17da5483c4fb7fad7b9ce7890465ed04d0cbe0"
            )
            .fluentPut("resolution", resolution)
            .fluentPut("dpi", dpi)
            .fluentPut("time_stamp", System.currentTimeMillis())
    }

    private fun encryptByRsa(plain: ByteArray): String {
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(
            X509EncodedKeySpec(Base64.decode(DEVICE_INFO_PUBLIC_KEY, Base64.DEFAULT))
        )
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        val output = ByteArrayOutputStream()
        for (offset in plain.indices step RSA_PLAIN_BLOCK_SIZE) {
            val size = minOf(RSA_PLAIN_BLOCK_SIZE, plain.size - offset)
            output.write(cipher.doFinal(plain, offset, size))
        }
        return Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    }

    private fun getMediaDrmId(): String =
        runCatching {
            val widevineUuid = UUID(-0x121074568629b532L, -0x5c37d8232ae2de13L)
            MediaDrm(widevineUuid).use { mediaDrm ->
                Base64.encodeToString(
                    mediaDrm.getPropertyByteArray(MediaDrm.PROPERTY_DEVICE_UNIQUE_ID),
                    Base64.NO_WRAP
                )
            }
        }.getOrDefault("")

    private fun getSignatureDigest(packageInfo: PackageInfo): String {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures
        } ?: return ""
        return signatures.joinToString(",") { signature ->
            sha256(signature.toByteArray())
        }
    }

    private fun ByteArray.toFixedBlock(size: Int): ByteArray =
        when {
            this.size == size -> this
            this.size == size + 1 && this[0] == 0.toByte() -> copyOfRange(1, this.size)
            this.size < size -> ByteArray(size - this.size) + this
            else -> error("Invalid RSA block size")
        }

    private fun ByteArray.indexOf(value: Byte, startIndex: Int): Int {
        for (index in startIndex until size) {
            if (this[index] == value) return index
        }
        return -1
    }

    private fun sha256Bytes(value: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))

    private fun sha256(value: String): String =
        sha256(value.toByteArray(Charsets.UTF_8))

    private fun sha256(value: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(value)
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    fun isValidDeviceModel(deviceModel: String): Boolean {
        val trimmed = deviceModel.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.any { it.code !in 0x20..0x7E }) return false
        return trimmed.lowercase(Locale.US) !in INVALID_DEVICE_MODELS
    }

    fun fallbackDeviceModel(phoneNumber: String, uniqueId: String): String {
        val fallbackSeed = sha256Bytes("model_fallback:$phoneNumber:$uniqueId")
        val modelIndex = (fallbackSeed[0].toInt() and 0xff) % ChaoxingDeviceCatalog.deviceModels.size
        return ChaoxingDeviceCatalog.deviceModels[modelIndex]
    }

    fun resolveLocalDeviceModel(phoneNumber: String, uniqueId: String): String {
        val localModel = localDeviceModel()
        return if (isValidDeviceModel(localModel)) {
            localModel
        } else {
            fallbackDeviceModel(phoneNumber, uniqueId)
        }
    }

    fun resolveLocalVirtualDeviceProfile(
        phoneNumber: String,
        uniqueId: String
    ): VirtualDeviceProfile? {
        val localModel = localDeviceModel()
        if (isValidDeviceModel(localModel)) return null
        val fallbackModel = fallbackDeviceModel(phoneNumber, uniqueId)
        return createVirtualDeviceProfile(phoneNumber, uniqueId, fallbackModel)
    }

    fun createVirtualDeviceProfile(
        phoneNumber: String,
        uniqueId: String,
        deviceModel: String
    ): VirtualDeviceProfile {
        val safeModel = deviceModel.trim().takeIf { isValidDeviceModel(it) }
            ?: fallbackDeviceModel(phoneNumber, uniqueId)
        val spec = ChaoxingDeviceCatalog.resolveBrandSpec(safeModel)
        val seed = sha256Bytes("profile:$phoneNumber:$uniqueId:$safeModel")
        val boardIndex = (seed[0].toInt() and 0xff) % spec.boards.size
        val osBuildIndex = (seed[1].toInt() and 0xff) % spec.osBuilds.size
        val displayIndex = (seed[2].toInt() and 0xff) % spec.displays.size
        val patch = 100 + ((seed[3].toInt() and 0xff) % 150)
        val (board, hardware) = spec.boards[boardIndex]
        val (osVer, rawBuildId) = spec.osBuilds[osBuildIndex]
        val buildId = rawBuildId
            .replace("{model}", safeModel)
            .replace("{prefix}", safeModel.substringBefore("-"))
        val (resolution, dpi) = spec.displays[displayIndex]
        val fingerprint = spec.fingerprintBuilder(safeModel, osVer, buildId, patch)
        val androidId = sha256("android_id:$phoneNumber:$uniqueId").take(16)
        val mediaDrmId = Base64.encodeToString(
            sha256Bytes("media_drm_id:$phoneNumber:$uniqueId"),
            Base64.NO_WRAP
        )
        val chromeVersionIndex = (seed[4].toInt() and 0xff) % ChaoxingDeviceCatalog.WEBVIEW_CHROME_VERSIONS.size
        val webViewChromeVersion = ChaoxingDeviceCatalog.WEBVIEW_CHROME_VERSIONS[chromeVersionIndex]
        return VirtualDeviceProfile(
            brand = spec.brand,
            model = safeModel,
            board = board,
            hardware = hardware,
            osVer = osVer,
            buildId = buildId,
            fingerprint = fingerprint,
            cpuAr = "arm64-v8a,armeabi-v7a,armeabi",
            resolution = resolution,
            dpi = dpi,
            androidId = androidId,
            mediaDrmId = mediaDrmId,
            webViewChromeVersion = webViewChromeVersion,
        )
    }

    fun virtualHttpAgent(profile: VirtualDeviceProfile): String =
        "Dalvik/2.1.0 (Linux; U; Android ${profile.osVer}; ${profile.model} Build/${profile.buildId})"

    fun virtualWebViewAgent(profile: VirtualDeviceProfile): String =
        "Mozilla/5.0 (Linux; Android ${profile.osVer}; ${profile.model} Build/${profile.buildId}; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/${profile.webViewChromeVersion} Mobile Safari/537.36"

    fun localWebViewHttpAgent(deviceModel: String, uniqueId: String): String {
        val seed = sha256Bytes("local_webview:$deviceModel:$uniqueId")
        val chromeVersion = ChaoxingDeviceCatalog.WEBVIEW_CHROME_VERSIONS[(seed[0].toInt() and 0xff) % ChaoxingDeviceCatalog.WEBVIEW_CHROME_VERSIONS.size]
        return "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}; $deviceModel Build/${Build.ID}; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/$chromeVersion Mobile Safari/537.36"
    }

    fun randomDeviceModel(): String = ChaoxingDeviceCatalog.deviceModels.random()

    fun randomUniqueId(): String = UUID.randomUUID().toString().replace("-", "")

    suspend fun getOrRandomUniqueId(context: Context, phoneNumber: String): String {
        val dataStore = context.chaoxingDataStore.data.first()
        val isLoginIdentity = dataStore.loginSession.phoneNumber == phoneNumber
        val index = dataStore.otherUsersList.indexOfFirst { it.phoneNumber == phoneNumber }
        val storedUniqueId = when {
            isLoginIdentity -> dataStore.loginSession.uniqueId
            index >= 0 -> dataStore.getOtherUsers(index).uniqueId
            else -> ""
        }
        if (storedUniqueId.isNotEmpty()) return storedUniqueId
        val generated = randomUniqueId()
        context.chaoxingDataStore.updateData { current ->
            if (current.loginSession.phoneNumber == phoneNumber) {
                if (current.loginSession.uniqueId.isNotEmpty()) return@updateData current
                return@updateData current.toBuilder()
                    .setLoginSession(current.loginSession.toBuilder().setUniqueId(generated))
                    .build()
            }
            val currentIndex =
                current.otherUsersList.indexOfFirst { it.phoneNumber == phoneNumber }
            if (currentIndex < 0 || current.getOtherUsers(currentIndex).uniqueId.isNotEmpty())
                return@updateData current
            current.toBuilder().setOtherUsers(
                currentIndex,
                current.getOtherUsers(currentIndex).toBuilder().setUniqueId(generated)
            ).build()
        }
        return generated
    }

    suspend fun getOrRandomDeviceModel(context: Context, phoneNumber: String): String {
        val dataStore = context.chaoxingDataStore.data.first()
        if (dataStore.loginSession.phoneNumber == phoneNumber) {
            val uniqueId = getOrRandomUniqueId(context, phoneNumber)
            return resolveLocalDeviceModel(phoneNumber, uniqueId)
        }
        val index = dataStore.otherUsersList.indexOfFirst { it.phoneNumber == phoneNumber }
        val storedDeviceModel = if (index >= 0) dataStore.getOtherUsers(index).deviceModel else ""
        if (isValidDeviceModel(storedDeviceModel)) return storedDeviceModel.trim()
        val generated = randomDeviceModel()
        if (index < 0) return generated
        context.chaoxingDataStore.updateData { current ->
            val currentIndex =
                current.otherUsersList.indexOfFirst { it.phoneNumber == phoneNumber }
            if (currentIndex < 0 ||
                isValidDeviceModel(current.getOtherUsers(currentIndex).deviceModel)
            ) {
                return@updateData current
            }
            current.toBuilder().setOtherUsers(
                currentIndex,
                current.getOtherUsers(currentIndex).toBuilder().setDeviceModel(generated)
            ).build()
        }
        return generated
    }

    suspend fun getOrRandomDeviceCode(context: Context, phoneNumber: String): String {
        val dataStore = context.chaoxingDataStore.data.first()
        if (dataStore.loginSession.phoneNumber == phoneNumber)
            return getCachedLocalMachineDeviceCode(context)
        val occupiedDeviceCodes = collectOccupiedDeviceCodes(
            dataStore,
            excludePhoneNumber = phoneNumber
        )
        val index = dataStore.otherUsersList.indexOfFirst { it.phoneNumber == phoneNumber }
        if (index < 0) return generateUniqueDeviceCode(occupiedDeviceCodes)
        val storedDeviceCode = dataStore.getOtherUsers(index).deviceCode
        if (isUsableDeviceCode(storedDeviceCode, occupiedDeviceCodes)) return storedDeviceCode
        val storedUniqueId = dataStore.getOtherUsers(index).uniqueId
        val generated = generateUniqueIdBasedDeviceCode(storedUniqueId, occupiedDeviceCodes)
        val updatedStore = context.chaoxingDataStore.updateData { current ->
            val currentIndex =
                current.otherUsersList.indexOfFirst { it.phoneNumber == phoneNumber }
            if (currentIndex < 0) return@updateData current
            val currentOccupied = collectOccupiedDeviceCodes(
                current,
                excludePhoneNumber = phoneNumber
            )
            val currentCode = current.getOtherUsers(currentIndex).deviceCode
            if (isUsableDeviceCode(currentCode, currentOccupied)) return@updateData current
            val finalCode = if (generated !in currentOccupied) {
                generated
            } else {
                generateUniqueIdBasedDeviceCode(
                    current.getOtherUsers(currentIndex).uniqueId,
                    currentOccupied
                )
            }
            current.toBuilder().setOtherUsers(
                currentIndex,
                current.getOtherUsers(currentIndex).toBuilder()
                    .setDeviceCode(finalCode)
                    .setIsNotRandomizedDeviceCode(false)
                    .build()
            ).build()
        }
        return updatedStore.otherUsersList.firstOrNull { it.phoneNumber == phoneNumber }?.deviceCode
            ?.takeIf { it.isNotEmpty() } ?: generated
    }

    fun isValidUserAgent(userAgent: String): Boolean =
        userAgent.all { it.code in 0x20..0x7E }

    fun localDeviceModel(): String =
        Build.MODEL.filter { it.code in 0x20..0x7E }.ifBlank { "Android" }

    fun systemHttpAgentTemplate(): String {
        val fallback =
            "Dalvik/2.1.0 (Linux; U; Android ${Build.VERSION.RELEASE}; {model} Build/${Build.ID})"
        val agent = System.getProperty("http.agent", "").orEmpty()
        if (agent.isBlank() || agent.any { it.code !in 0x20..0x7E }) return fallback
        val model = localDeviceModel()
        val modelSegment = Regex("(Android [^;)]*;\\s*)${Regex.escape(model)}(\\s+Build/)")
        if (!modelSegment.containsMatchIn(agent)) return fallback
        return agent.replace(modelSegment) { match ->
            match.groupValues[1] + "{model}" + match.groupValues[2]
        }
    }

    fun overrideDeviceModel(userAgent: String, model: String): String =
        userAgent
            .replace(UA_DEVICE_SEGMENT, "(device:$model)")
            .replace(UA_BUILD_MODEL_SEGMENT) { match ->
                match.groupValues[1] + model + match.groupValues[2]
            }

    fun buildUserAgent(
        httpAgent: String,
        deviceModel: String,
        packageName: String,
        productId: String,
        versionName: String,
        versionCode: String,
        apiVersion: String,
        uniqueId: String,
        isAzeroth: Boolean = false,
        language: String = "zh_CN"
    ): String {
        val channel = if (isAzeroth) UA_CHANNEL_AZEROTH else UA_CHANNEL_KALIMDOR
        val core = "(device:$deviceModel) Language/$language $packageName/" +
                "ChaoXingStudy_${productId}_${versionName}" +
                "_android_phone_${versionCode}_$apiVersion ($channel)_$uniqueId"
        val schild = MessageDigest.getInstance("MD5")
            .digest("(schild:$UA_SCHILD_SALT) $core".toByteArray())
            .joinToString("") { "%02x".format(it) }
        return "$httpAgent (schild:$schild) $core"
    }
}
