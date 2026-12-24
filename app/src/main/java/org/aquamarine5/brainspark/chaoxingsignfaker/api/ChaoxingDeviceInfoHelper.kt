/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.api

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.media.MediaDrm
import android.os.Build
import android.provider.Settings
import android.util.Base64
import com.alibaba.fastjson2.JSONObject
import kotlinx.coroutines.flow.first
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.UaHeaderDebugLogger
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.requirePredictable
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

object ChaoxingDeviceInfoHelper {
    private const val DEVICE_INFO_PUBLIC_KEY =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQC79d8Ot0hCbxxSISC6x8SCwTBspFSzlLKHJUYqoFNu1TSRaw4hEYkOnvEaL1VyoxV6HXcDrzwYvaFZaZaPQPFnfCHZy5dQwxcmifgSHqS+oKXw40Ys4cVIqnU5d90S7EWSRdBglX489jlqVaNcQSkDx2TYmC+DbAq9FV/BU09ISQIDAQAB"
    private const val RSA_PLAIN_BLOCK_SIZE = 117
    private const val DEVICE_FLAG_INFO_KEY = "QrCbNY@MuK1X8HGw"
    private val INVALID_UNIQUE_ID_REGEX = Regex("^0{16,64}$")
    private val INVALID_DEVICE_MODELS =
        setOf("unknown", "android", "null", "none", "n/a", "generic", "sdk", "emulator")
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
    private fun encryptDeviceCode(plainUniqueId: String): String {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(DEVICE_FLAG_INFO_KEY.toByteArray(Charsets.UTF_8), "AES")
        )
        return Base64.encodeToString(
            cipher.doFinal(plainUniqueId.toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP
        )
    }

    suspend fun getLocalMachineDeviceCode(context: Context): String {
        val uniqueId = getLocalMachineUniqueId(context)
        if (uniqueId.isEmpty()) return ""
        return encryptDeviceCode(uniqueId)
    }

    fun isLegacyRandomizedDeviceCode(deviceCode: String): Boolean {
        if (deviceCode.isEmpty()) return false
        val decoded = runCatching { Base64.decode(deviceCode, Base64.DEFAULT) }.getOrNull()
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

    suspend fun getCachedLocalMachineDeviceCode(context: Context): String {
        val dataStore = context.chaoxingDataStore.data.first()
        val storedDeviceCode = dataStore.loginSession.deviceCode
        if (storedDeviceCode.isNotEmpty() && !isLegacyRandomizedDeviceCode(storedDeviceCode)) {
            return storedDeviceCode
        }
        val generatedDeviceCode = getLocalMachineDeviceCode(context)
        val isNotRandomizedDeviceCode = generatedDeviceCode.isNotEmpty()
        val occupiedDeviceCodes = collectOccupiedDeviceCodes(
            dataStore,
            excludePhoneNumber = dataStore.loginSession.phoneNumber
        )
        val deviceCode = if (isNotRandomizedDeviceCode) {
            generatedDeviceCode
        } else {
            generateUniqueDeviceCode(occupiedDeviceCodes)
        }
        return context.chaoxingDataStore.updateData { currentDataStore ->
            val currentDeviceCode = currentDataStore.loginSession.deviceCode
            if (currentDeviceCode.isNotEmpty() && !isLegacyRandomizedDeviceCode(currentDeviceCode)) {
                currentDataStore
            } else {
                currentDataStore.toBuilder().setLoginSession(
                    currentDataStore.loginSession.toBuilder()
                        .setDeviceCode(deviceCode)
                        .setIsNotRandomizedDeviceCode(isNotRandomizedDeviceCode)
                        .build()
                ).build()
            }
        }.loginSession.deviceCode
    }

    fun randomizedDeviceCode(): String {
        var virtualOaid = UUID.randomUUID().toString().lowercase(Locale.US)
        while (INVALID_UNIQUE_ID_REGEX.matches(virtualOaid.replace("-", ""))) {
            virtualOaid = UUID.randomUUID().toString().lowercase(Locale.US)
        }
        return encryptDeviceCode(virtualOaid)
    }

    /**
     * 已移除友盟 SDK（UMConfigure.getOaid），不再采集本机 OAID；
     * 返回空字符串由 getCachedLocalMachineDeviceCode 回退至持久化的虚拟 OAID 加密设备码。
     */
    private fun getLocalMachineUniqueId(@Suppress("UNUSED_PARAMETER") context: Context): String = ""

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
        val generated = generateUniqueDeviceCode(occupiedDeviceCodes)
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
                generateUniqueDeviceCode(currentOccupied)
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
