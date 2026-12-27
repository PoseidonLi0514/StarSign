package io.starsign.app.api

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.provider.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 本机 OAID 采集状态：用于决定 `deviceCode` 生成分支、设置页展示以及诊断日志脱敏上报。
 */
enum class LocalOaidStatus(val wireName: String) {
    /** 已成功读取到有效的系统 OAID（与官方学在西电优先读取分支一致）。 */
    OK("ok"),

    /** 设备具备 OAID 通道，但返回空值、全 0 或系统开启了限制广告跟踪。 */
    ZERO_OR_LIMITED("zero_or_limited"),

    /** 设备未内置受支持的厂商/MSA OAID 服务（常见于模拟器、海外 ROM 等）。 */
    UNSUPPORTED("unsupported"),

    /** 厂商通道存在但 IPC/反射/Provider 读取过程中出现异常。 */
    ERROR("error")
}

/**
 * 本机 OAID 采集结果快照。注意：诊断日志与 UI 仅允许暴露状态、通道与长度，严禁输出 [oaid] 原文。
 */
data class LocalOaidResult(
    val status: LocalOaidStatus,
    val oaid: String = "",
    val provider: String = "none",
    val errorSummary: String? = null
) {
    val isAvailable: Boolean
        get() = status == LocalOaidStatus.OK && oaid.isNotEmpty()

    val oaidLength: Int
        get() = oaid.length
}

/**
 * 纯逻辑 OAID 合法性校验工具（对齐学在西电 `rn/b.java:51-54`，便于 JVM 单元测试）。
 */
internal object OaidValidator {
    private val INVALID_ZERO_REGEX = Regex("^0{16,64}$")

    fun isInvalidZeroOaid(raw: String): Boolean {
        val normalized = raw.trim().replace("-", "")
        return normalized.isNotEmpty() && INVALID_ZERO_REGEX.matches(normalized)
    }

    fun evaluateRawOaid(
        rawOaid: String?,
        isTrackLimited: Boolean = false,
        provider: String
    ): LocalOaidResult {
        if (isTrackLimited) {
            return LocalOaidResult(
                status = LocalOaidStatus.ZERO_OR_LIMITED,
                provider = provider
            )
        }
        val trimmed = rawOaid?.trim().orEmpty()
        if (trimmed.isEmpty() || isInvalidZeroOaid(trimmed)) {
            return LocalOaidResult(
                status = LocalOaidStatus.ZERO_OR_LIMITED,
                provider = provider
            )
        }
        return LocalOaidResult(
            status = LocalOaidStatus.OK,
            oaid = trimmed,
            provider = provider
        )
    }
}

/**
 * 纯本地、零第三方遥测上报的真机 OAID 采集器：
 * 通过各主流厂商系统暴露的反射 / ContentProvider / AIDL Binder 本地 IPC 读取设备 OAID，
 * 避免重新引入友盟等商业 SDK 的 PII 上报。
 */
object LocalOaidReader {
    private const val BIND_TIMEOUT_MS = 2_000L

    private val queryMutex = Mutex()
    private val _latestResult = MutableStateFlow<LocalOaidResult?>(null)
    val latestResult: StateFlow<LocalOaidResult?> = _latestResult.asStateFlow()

    @Volatile
    private var cachedResult: LocalOaidResult? = null

    fun providerDisplayName(provider: String): String = when (provider) {
        "xiaomi" -> "小米 / HyperOS"
        "honor" -> "荣耀 MagicOS"
        "huawei" -> "华为 / 鸿蒙"
        "oppo_heytap", "oppo_oplus" -> "OPPO / 一加 / realme"
        "vivo" -> "vivo / iQOO"
        "samsung" -> "三星 One UI"
        "lenovo" -> "联想 / 摩托罗拉"
        "meizu" -> "魅族 Flyme"
        "nubia" -> "努比亚 / 红魔"
        "asus" -> "华硕"
        "coolpad" -> "酷派"
        "freeme" -> "卓易 OS"
        "msa" -> "MSA 系统服务"
        else -> "未知通道"
    }

    suspend fun getOaid(
        context: Context,
        forceRefresh: Boolean = false
    ): LocalOaidResult {
        if (!forceRefresh) {
            cachedResult?.let { return it }
        }
        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            queryMutex.withLock {
                if (!forceRefresh) {
                    cachedResult?.let { return@withLock it }
                }
                val result = probeAllProviders(appContext)
                cachedResult = result
                _latestResult.value = result
                result
            }
        }
    }

    private fun probeAllProviders(context: Context): LocalOaidResult {
        var fallbackResult: LocalOaidResult? = null
        fun consider(candidate: LocalOaidResult?): LocalOaidResult? {
            if (candidate == null) return null
            if (candidate.isAvailable) return candidate
            val currentFallback = fallbackResult
            // 保留最具诊断价值的非 OK 状态（优先 ZERO_OR_LIMITED > ERROR > UNSUPPORTED）
            if (currentFallback == null ||
                candidate.status == LocalOaidStatus.ZERO_OR_LIMITED ||
                (currentFallback.status == LocalOaidStatus.UNSUPPORTED && candidate.status == LocalOaidStatus.ERROR)
            ) {
                fallbackResult = candidate
            }
            return null
        }

        // 1. 优先按本机 ROM / 厂商特征匹配对应通道
        val primaryProbes: List<() -> LocalOaidResult?> = buildList {
            if (isXiaomiFamily()) add { readXiaomiOaid(context) }
            if (isHonorOnly()) add { readHonorOaid(context) }
            if (isHuaweiOrHonorFamily()) add { readHuaweiOaid(context) }
            if (isOppoFamily()) {
                add { readOppoHeyTapOaid(context) }
                add { readOppoOplusOaid(context) }
            }
            if (isVivoFamily()) add { readVivoOaid(context) }
            if (isSamsungFamily()) add { readSamsungOaid(context) }
            if (isLenovoOrMotoFamily()) add { readLenovoOaid(context) }
            if (isMeizuFamily()) add { readMeizuOaid(context) }
            if (isNubiaFamily()) add { readNubiaOaid(context) }
            if (isAsusFamily()) add { readAsusOaid(context) }
            if (isCoolpadFamily(context)) add { readCoolpadOaid(context) }
            if (isFreemeFamily()) add { readFreemeOaid(context) }
        }
        for (probe in primaryProbes) {
            consider(probe())?.let { return it }
        }

        // 2. 兜底尝试通用 MSA 服务（中兴及其他接入 MSA 系统服务的机型）
        if (isPackageInstalled(context, "com.mdid.msa")) {
            consider(readMsaOaid(context))?.let { return it }
        }

        // 3. 若厂商字段被改写/子品牌未命中，再基于已安装系统服务包做一次静默兜底探测
        if (fallbackResult == null) {
            val serviceFallbackProbes: List<Pair<() -> Boolean, () -> LocalOaidResult?>> = listOf(
                { isHonorServiceAvailable(context) } to { readHonorOaid(context) },
                { findHuaweiHmsPackage(context) != null } to { readHuaweiOaid(context) },
                { isPackageInstalled(context, "com.heytap.openid") } to { readOppoHeyTapOaid(context) },
                { isPackageInstalled(context, "com.coloros.mcs") } to { readOppoOplusOaid(context) },
                { resolveProvider(context, "com.vivo.vms.IdProvider") } to { readVivoOaid(context) },
                { isPackageInstalled(context, "com.samsung.android.deviceidservice") } to { readSamsungOaid(context) },
                { isPackageInstalled(context, "com.zui.deviceidservice") } to { readLenovoOaid(context) },
                { resolveProvider(context, "com.meizu.flyme.openidsdk") } to { readMeizuOaid(context) },
                { isPackageInstalled(context, "com.android.creator") } to { readFreemeOaid(context) }
            )
            for ((isPresent, probe) in serviceFallbackProbes) {
                if (isPresent()) {
                    consider(probe())?.let { return it }
                }
            }
        }

        return fallbackResult ?: LocalOaidResult(
            status = LocalOaidStatus.UNSUPPORTED,
            provider = "none"
        )
    }

    // ====================== 1. 小米 / Redmi / POCO / 黑鲨 ======================

    @SuppressLint("PrivateApi")
    private fun readXiaomiOaid(context: Context): LocalOaidResult? {
        val providerClass = runCatching {
            Class.forName("com.android.id.impl.IdProviderImpl")
        }.getOrNull() ?: return null

        return runCatching {
            val instance = providerClass.getDeclaredConstructor().newInstance()
            val method = providerClass.getMethod("getOAID", Context::class.java)
            val oaid = method.invoke(instance, context) as? String
            OaidValidator.evaluateRawOaid(oaid, provider = "xiaomi")
        }.getOrElse { throwable ->
            errorResult("xiaomi", throwable)
        }
    }

    // ====================== 2. 荣耀 MagicOS（独立 AIDL） ======================

    private fun isHonorServiceAvailable(context: Context): Boolean {
        if (!isPackageInstalled(context, "com.hihonor.id")) return false
        val intent = Intent("com.hihonor.id.HnOaIdService").setPackage("com.hihonor.id")
        return runCatching {
            context.packageManager.queryIntentServices(intent, 0).isNotEmpty()
        }.getOrDefault(false)
    }

    private fun readHonorOaid(context: Context): LocalOaidResult? {
        if (!isHonorServiceAvailable(context)) return null

        // 对齐荣耀 AdvertisingIdClient：优先读取 Settings.Global 缓存（oaid + oaid_limit_state）
        runCatching {
            val cr = context.contentResolver
            val limitState = Settings.Global.getString(cr, "oaid_limit_state")
            val cachedOaid = Settings.Global.getString(cr, "oaid")
            if (!limitState.isNullOrEmpty() && !cachedOaid.isNullOrEmpty()) {
                return OaidValidator.evaluateRawOaid(
                    rawOaid = cachedOaid,
                    isTrackLimited = limitState.toBoolean(),
                    provider = "honor"
                )
            }
        }

        // 绑定 com.hihonor.id.HnOaIdService，通过 IOAIDService(tx=2,3) + IOAIDCallBack 异步接收结果
        val intent = Intent("com.hihonor.id.HnOaIdService").setPackage("com.hihonor.id")
        val latch = CountDownLatch(2)
        val oaidRef = AtomicReference<String?>(null)
        val isLimitedRef = AtomicReference(false)
        val errorRef = AtomicReference<Throwable?>(null)
        val isBound = AtomicBoolean(false)

        val oaidCallback = createHonorCallback { retCode, bundle ->
            if (retCode == 0 && bundle != null) {
                oaidRef.set(bundle.getString("oa_id_flag"))
            }
            latch.countDown()
        }
        val limitCallback = createHonorCallback { retCode, bundle ->
            if (retCode == 0 && bundle != null) {
                isLimitedRef.set(bundle.getBoolean("oa_id_limit_state", false))
            }
            latch.countDown()
        }

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service == null) {
                    latch.countDown()
                    latch.countDown()
                    return
                }
                runCatching {
                    transactHonorService(service, HONOR_TX_GET_OAID, oaidCallback)
                    transactHonorService(service, HONOR_TX_IS_TRACK_LIMITED, limitCallback)
                }.onFailure { throwable ->
                    errorRef.set(throwable)
                    latch.countDown()
                    latch.countDown()
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                latch.countDown()
                latch.countDown()
            }
        }

        return try {
            val bound = runCatching {
                context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            }.getOrElse { throwable ->
                return errorResult("honor", throwable)
            }
            if (!bound) {
                return LocalOaidResult(
                    status = LocalOaidStatus.ERROR,
                    provider = "honor",
                    errorSummary = "bindService=false"
                )
            }
            isBound.set(true)
            val completed = runCatching {
                latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            }.getOrElse { throwable ->
                if (throwable is InterruptedException) Thread.currentThread().interrupt()
                return errorResult("honor", throwable)
            }
            errorRef.get()?.let { return errorResult("honor", it) }
            if (!completed && oaidRef.get().isNullOrEmpty() && !isLimitedRef.get()) {
                return LocalOaidResult(
                    status = LocalOaidStatus.ERROR,
                    provider = "honor",
                    errorSummary = "timeout"
                )
            }
            OaidValidator.evaluateRawOaid(
                rawOaid = oaidRef.get(),
                isTrackLimited = isLimitedRef.get(),
                provider = "honor"
            )
        } finally {
            if (isBound.compareAndSet(true, false)) {
                runCatching { context.unbindService(connection) }
            }
        }
    }

    private fun transactHonorService(service: IBinder, code: Int, callback: Binder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(HONOR_SERVICE_DESCRIPTOR)
            data.writeStrongBinder(callback)
            service.transact(code, data, reply, 0)
            reply.readException()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun createHonorCallback(onBundleResult: (Int, Bundle?) -> Unit): Binder =
        object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                when (code) {
                    INTERFACE_TRANSACTION -> {
                        reply?.writeString(HONOR_CALLBACK_DESCRIPTOR)
                        return true
                    }

                    1 -> {
                        data.enforceInterface(HONOR_CALLBACK_DESCRIPTOR)
                        data.readInt()
                        data.readLong()
                        data.readInt()
                        data.readFloat()
                        data.readDouble()
                        data.readString()
                        reply?.writeNoException()
                        return true
                    }

                    2 -> {
                        data.enforceInterface(HONOR_CALLBACK_DESCRIPTOR)
                        val retCode = data.readInt()
                        val bundle = if (data.readInt() != 0) {
                            Bundle.CREATOR.createFromParcel(data)
                        } else {
                            null
                        }
                        onBundleResult(retCode, bundle)
                        reply?.writeNoException()
                        return true
                    }

                    else -> return super.onTransact(code, data, reply, flags)
                }
            }
        }

    // ====================== 3. 华为 / 鸿蒙 / 老荣耀 ======================

    private fun findHuaweiHmsPackage(context: Context): String? =
        HUAWEI_HMS_PACKAGES.firstOrNull { isPackageInstalled(context, it) }

    private fun readHuaweiOaid(context: Context): LocalOaidResult? {
        // 3a. Settings.Global 明文缓存（EMUI / HarmonyOS 常用快速路径）
        runCatching {
            val cr = context.contentResolver
            val cachedOaid = Settings.Global.getString(cr, "pps_oaid")
            val cachedLimit = Settings.Global.getString(cr, "pps_track_limit")
            if (!cachedOaid.isNullOrEmpty() && !cachedLimit.isNullOrEmpty()) {
                return OaidValidator.evaluateRawOaid(
                    rawOaid = cachedOaid,
                    isTrackLimited = cachedLimit.toBoolean(),
                    provider = "huawei"
                )
            }
        }

        // 3b. HarmonyOS 3+/4+ ContentProvider 接口（com.huawei.hwid.pps.apiprovider/oaid/query）
        if (resolveProvider(context, HUAWEI_OAID_PROVIDER_AUTHORITY)) {
            val providerResult = runCatching {
                val uri = Uri.parse("content://$HUAWEI_OAID_PROVIDER_AUTHORITY/oaid/query")
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val oaidIndex = cursor.getColumnIndex("oaid")
                    val limitIndex = cursor.getColumnIndex("limit_track")
                    if (oaidIndex < 0) return@use null
                    val oaid = cursor.getString(oaidIndex)
                    val isLimited = if (limitIndex >= 0) {
                        cursor.getString(limitIndex)?.toBoolean() ?: false
                    } else {
                        false
                    }
                    OaidValidator.evaluateRawOaid(oaid, isLimited, provider = "huawei")
                }
            }.getOrNull()
            if (providerResult != null &&
                (providerResult.isAvailable || providerResult.status == LocalOaidStatus.ZERO_OR_LIMITED)
            ) {
                return providerResult
            }
        }

        // 3c. HMS Core AIDL 接口（OpenDeviceIdentifierService）
        val hmsPackage = findHuaweiHmsPackage(context) ?: return null
        val intent = Intent("com.uodis.opendevice.OPENIDS_SERVICE").setPackage(hmsPackage)
        return bindAndQuery(context, intent, provider = "huawei") { binder ->
            val oaid = transactString(binder, HUAWEI_DESCRIPTOR, IBinder.FIRST_CALL_TRANSACTION)
            val isLimited = transactBoolean(binder, HUAWEI_DESCRIPTOR, IBinder.FIRST_CALL_TRANSACTION + 1)
            OaidValidator.evaluateRawOaid(oaid, isLimited, provider = "huawei")
        }
    }

    // ====================== 4. OPPO / 一加 / realme ======================

    private fun readOppoHeyTapOaid(context: Context): LocalOaidResult? {
        if (!isPackageInstalled(context, "com.heytap.openid")) return null
        val signSha1 = readOwnSigningCertSha1(context)
            ?: return LocalOaidResult(
                status = LocalOaidStatus.ERROR,
                provider = "oppo_heytap",
                errorSummary = "missing_signing_sha1"
            )
        val intent = Intent("action.com.heytap.openid.OPEN_ID_SERVICE").apply {
            component = ComponentName("com.heytap.openid", "com.heytap.openid.IdentifyService")
        }
        return bindAndQuery(context, intent, provider = "oppo_heytap") { binder ->
            val oaid = transactOppoSerId(binder, HEYTAP_DESCRIPTOR, context.packageName, signSha1)
            OaidValidator.evaluateRawOaid(oaid, provider = "oppo_heytap")
        }
    }

    private fun readOppoOplusOaid(context: Context): LocalOaidResult? {
        if (!isPackageInstalled(context, "com.coloros.mcs")) return null
        val signSha1 = readOwnSigningCertSha1(context)
            ?: return LocalOaidResult(
                status = LocalOaidStatus.ERROR,
                provider = "oppo_oplus",
                errorSummary = "missing_signing_sha1"
            )
        val intent = Intent("action.com.oplus.stdid.ID_SERVICE").apply {
            component = ComponentName("com.coloros.mcs", "com.oplus.stdid.IdentifyService")
        }
        return bindAndQuery(context, intent, provider = "oppo_oplus") { binder ->
            val oaid = transactOppoSerId(binder, OPLUS_DESCRIPTOR, context.packageName, signSha1)
            OaidValidator.evaluateRawOaid(oaid, provider = "oppo_oplus")
        }
    }

    private fun transactOppoSerId(
        binder: IBinder,
        descriptor: String,
        pkgName: String,
        signSha1: String
    ): String? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            data.writeString(pkgName)
            data.writeString(signSha1)
            data.writeString("OUID")
            binder.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0)
            reply.readException()
            reply.readString()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    @SuppressLint("PackageManagerGetSignatures")
    private fun readOwnSigningCertSha1(context: Context): String? = runCatching {
        val pm = context.packageManager
        val pkgName = context.packageName
        val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    pkgName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
            val signingInfo = info.signingInfo
            val signatures = if (signingInfo?.hasMultipleSigners() == true) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo?.signingCertificateHistory ?: signingInfo?.apkContentsSigners
            }
            signatures?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()?.toByteArray()
        } ?: return@runCatching null

        MessageDigest.getInstance("SHA1")
            .digest(certBytes)
            .joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xFF) }
    }.getOrNull()

    // ====================== 5. vivo / iQOO ======================

    private fun readVivoOaid(context: Context): LocalOaidResult? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val isFlagSupported = readSysProperty("persist.sys.identifierid.supported") == "1" ||
            readSysProperty("persist.sys.identifierid") == "1"
        val isProviderResolved = resolveProvider(context, "com.vivo.vms.IdProvider")
        if (!isFlagSupported && !isProviderResolved) return null

        return runCatching {
            val uri = Uri.parse("content://com.vivo.vms.IdProvider/IdentifierId/OAID")
            val oaid = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val index = cursor.getColumnIndex("value")
                if (index >= 0) cursor.getString(index) else null
            }
            OaidValidator.evaluateRawOaid(oaid, provider = "vivo")
        }.getOrElse { throwable ->
            errorResult("vivo", throwable)
        }
    }

    // ====================== 6. 三星 One UI ======================

    private fun readSamsungOaid(context: Context): LocalOaidResult? {
        if (!isPackageInstalled(context, "com.samsung.android.deviceidservice")) return null
        val intent = Intent().setClassName(
            "com.samsung.android.deviceidservice",
            "com.samsung.android.deviceidservice.DeviceIdService"
        )
        return bindAndQuery(context, intent, provider = "samsung") { binder ->
            val oaid = transactString(binder, SAMSUNG_DESCRIPTOR, IBinder.FIRST_CALL_TRANSACTION)
            OaidValidator.evaluateRawOaid(oaid, provider = "samsung")
        }
    }

    // ====================== 7. 联想 / 摩托罗拉 / ZUK ======================

    private fun readLenovoOaid(context: Context): LocalOaidResult? {
        if (!isPackageInstalled(context, "com.zui.deviceidservice")) return null
        val intent = Intent().setClassName(
            "com.zui.deviceidservice",
            "com.zui.deviceidservice.DeviceidService"
        )
        return bindAndQuery(context, intent, provider = "lenovo") { binder ->
            val isSupported = transactBoolean(binder, LENOVO_DESCRIPTOR, IBinder.FIRST_CALL_TRANSACTION + 2)
            if (!isSupported) {
                return@bindAndQuery LocalOaidResult(
                    status = LocalOaidStatus.ZERO_OR_LIMITED,
                    provider = "lenovo"
                )
            }
            val oaid = transactString(binder, LENOVO_DESCRIPTOR, IBinder.FIRST_CALL_TRANSACTION)
            OaidValidator.evaluateRawOaid(oaid, provider = "lenovo")
        }
    }

    // ====================== 8. 魅族 Flyme ======================

    private fun readMeizuOaid(context: Context): LocalOaidResult? {
        if (!resolveProvider(context, "com.meizu.flyme.openidsdk")) return null
        return runCatching {
            val uri = Uri.parse("content://com.meizu.flyme.openidsdk/")
            val oaid = context.contentResolver.query(uri, null, null, arrayOf("oaid"), null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val valueIndex = cursor.getColumnIndex("value")
                if (valueIndex >= 0) cursor.getString(valueIndex) else null
            }
            OaidValidator.evaluateRawOaid(oaid, provider = "meizu")
        }.getOrElse { throwable ->
            errorResult("meizu", throwable)
        }
    }

    // ====================== 9. 努比亚 / 红魔 ======================

    private fun readNubiaOaid(context: Context): LocalOaidResult? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val uri = Uri.parse("content://cn.nubia.identity/identity")
            val client = context.contentResolver.acquireContentProviderClient(uri)
                ?: return@runCatching null
            val bundle = try {
                client.call("getOAID", null, null)
            } finally {
                client.close()
            }
            val code = bundle?.getInt("code", -1) ?: -1
            val oaid = if (code == 0) bundle?.getString("id") else null
            OaidValidator.evaluateRawOaid(oaid, provider = "nubia")
        }.getOrElse { throwable ->
            errorResult("nubia", throwable)
        }
    }

    // ====================== 10. 华硕 / 酷派 / 卓易 / 通用 MSA ======================

    private fun readAsusOaid(context: Context): LocalOaidResult? {
        if (!isPackageInstalled(context, "com.asus.msa.SupplementaryDID")) return null
        val intent = Intent("com.asus.msa.action.ACCESS_DID").apply {
            component = ComponentName(
                "com.asus.msa.SupplementaryDID",
                "com.asus.msa.SupplementaryDID.SupplementaryDIDService"
            )
        }
        return bindAndQuery(context, intent, provider = "asus") { binder ->
            val isSupported = transactBoolean(binder, ASUS_DESCRIPTOR, IBinder.FIRST_CALL_TRANSACTION)
            if (!isSupported) {
                return@bindAndQuery LocalOaidResult(
                    status = LocalOaidStatus.ZERO_OR_LIMITED,
                    provider = "asus"
                )
            }
            val oaid = transactString(binder, ASUS_DESCRIPTOR, IBinder.FIRST_CALL_TRANSACTION + 2)
            OaidValidator.evaluateRawOaid(oaid, provider = "asus")
        }
    }

    private fun readCoolpadOaid(context: Context): LocalOaidResult? {
        if (!isPackageInstalled(context, "com.coolpad.deviceidsupport")) return null
        val intent = Intent().apply {
            component = ComponentName(
                "com.coolpad.deviceidsupport",
                "com.coolpad.deviceidsupport.DeviceIdService"
            )
        }
        return bindAndQuery(context, intent, provider = "coolpad") { binder ->
            val oaid = transactStringWithArg(
                binder,
                COOLPAD_DESCRIPTOR,
                IBinder.FIRST_CALL_TRANSACTION + 1,
                context.packageName
            )
            OaidValidator.evaluateRawOaid(oaid, provider = "coolpad")
        }
    }

    private fun readFreemeOaid(context: Context): LocalOaidResult? {
        if (!isPackageInstalled(context, "com.android.creator")) return null
        val intent = Intent("android.service.action.msa").setPackage("com.android.creator")
        return bindAndQuery(context, intent, provider = "freeme") { binder ->
            val isSupported = transactBoolean(binder, FREEME_DESCRIPTOR, IBinder.FIRST_CALL_TRANSACTION)
            if (!isSupported) {
                return@bindAndQuery LocalOaidResult(
                    status = LocalOaidStatus.ZERO_OR_LIMITED,
                    provider = "freeme"
                )
            }
            val oaid = transactString(binder, FREEME_DESCRIPTOR, IBinder.FIRST_CALL_TRANSACTION + 2)
            OaidValidator.evaluateRawOaid(oaid, provider = "freeme")
        }
    }

    private fun readMsaOaid(context: Context): LocalOaidResult? {
        if (!isPackageInstalled(context, "com.mdid.msa")) return null
        // 尽量预启动 MsaKlService；Android 12+ 后台启动限制下若失败则忽略，直接尝试绑定 MsaIdService
        runCatching {
            val startIntent = Intent("com.bun.msa.action.start.service").apply {
                setClassName("com.mdid.msa", "com.mdid.msa.service.MsaKlService")
                putExtra("com.bun.msa.param.pkgname", context.packageName)
            }
            context.startForegroundService(startIntent)
        }
        val bindIntent = Intent("com.bun.msa.action.bindto.service").apply {
            setClassName("com.mdid.msa", "com.mdid.msa.service.MsaIdService")
            putExtra("com.bun.msa.param.pkgname", context.packageName)
        }
        return bindAndQuery(context, bindIntent, provider = "msa") { binder ->
            val isSupported = transactBoolean(binder, MSA_DESCRIPTOR, IBinder.FIRST_CALL_TRANSACTION)
            if (!isSupported) {
                return@bindAndQuery LocalOaidResult(
                    status = LocalOaidStatus.ZERO_OR_LIMITED,
                    provider = "msa"
                )
            }
            val oaid = transactString(binder, MSA_DESCRIPTOR, IBinder.FIRST_CALL_TRANSACTION + 2)
            OaidValidator.evaluateRawOaid(oaid, provider = "msa")
        }
    }

    // ====================== 通用 Binder 绑定与事务辅助 ======================

    private fun bindAndQuery(
        context: Context,
        intent: Intent,
        provider: String,
        caller: (IBinder) -> LocalOaidResult
    ): LocalOaidResult {
        val latch = CountDownLatch(1)
        val binderRef = AtomicReference<IBinder?>(null)
        val isBound = AtomicBoolean(false)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                binderRef.set(service)
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                latch.countDown()
            }
        }

        return try {
            val bound = runCatching {
                context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            }.getOrElse { throwable ->
                return errorResult(provider, throwable)
            }
            if (!bound) {
                return LocalOaidResult(
                    status = LocalOaidStatus.ERROR,
                    provider = provider,
                    errorSummary = "bindService=false"
                )
            }
            isBound.set(true)
            val connected = runCatching {
                latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            }.getOrElse { throwable ->
                if (throwable is InterruptedException) Thread.currentThread().interrupt()
                return errorResult(provider, throwable)
            }
            val binder = binderRef.get()
            if (!connected || binder == null) {
                return LocalOaidResult(
                    status = LocalOaidStatus.ERROR,
                    provider = provider,
                    errorSummary = if (!connected) "timeout" else "null_binder"
                )
            }
            runCatching {
                caller(binder)
            }.getOrElse { throwable ->
                if (throwable is CancellationException) throw throwable
                errorResult(provider, throwable)
            }
        } finally {
            if (isBound.compareAndSet(true, false)) {
                runCatching { context.unbindService(connection) }
            }
        }
    }

    private fun transactString(binder: IBinder, descriptor: String, code: Int): String? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            binder.transact(code, data, reply, 0)
            reply.readException()
            reply.readString()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun transactStringWithArg(
        binder: IBinder,
        descriptor: String,
        code: Int,
        arg: String
    ): String? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            data.writeString(arg)
            binder.transact(code, data, reply, 0)
            reply.readException()
            reply.readString()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun transactBoolean(binder: IBinder, descriptor: String, code: Int): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            binder.transact(code, data, reply, 0)
            reply.readException()
            reply.readInt() != 0
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    // ====================== ROM 与系统包探测工具 ======================

    private fun isPackageInstalled(context: Context, packageName: String): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        }.getOrDefault(false)

    private fun resolveProvider(context: Context, authority: String): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveContentProvider(
                    authority,
                    PackageManager.ComponentInfoFlags.of(0L)
                ) != null
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveContentProvider(authority, 0) != null
            }
        }.getOrDefault(false)

    @SuppressLint("PrivateApi")
    private fun readSysProperty(key: String): String = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val method = clazz.getMethod("get", String::class.java, String::class.java)
        (method.invoke(clazz, key, "") as? String).orEmpty()
    }.getOrDefault("")

    private fun errorResult(provider: String, throwable: Throwable): LocalOaidResult =
        LocalOaidResult(
            status = LocalOaidStatus.ERROR,
            provider = provider,
            errorSummary = throwable.javaClass.simpleName
        )

    private fun isXiaomiFamily(): Boolean =
        Build.MANUFACTURER.equals("XIAOMI", ignoreCase = true) ||
            Build.BRAND.equals("XIAOMI", ignoreCase = true) ||
            Build.BRAND.equals("REDMI", ignoreCase = true) ||
            Build.BRAND.equals("POCO", ignoreCase = true) ||
            Build.MANUFACTURER.equals("BLACKSHARK", ignoreCase = true) ||
            Build.BRAND.equals("BLACKSHARK", ignoreCase = true) ||
            readSysProperty("ro.miui.ui.version.name").isNotEmpty()

    private fun isHuaweiOnly(): Boolean =
        Build.MANUFACTURER.equals("HUAWEI", ignoreCase = true) ||
            Build.BRAND.equals("HUAWEI", ignoreCase = true)

    private fun isHonorOnly(): Boolean =
        !isHuaweiOnly() && (
            Build.MANUFACTURER.equals("HONOR", ignoreCase = true) ||
                Build.BRAND.equals("HONOR", ignoreCase = true)
            )

    private fun isHuaweiOrHonorFamily(): Boolean =
        isHuaweiOnly() ||
            Build.MANUFACTURER.equals("HONOR", ignoreCase = true) ||
            Build.BRAND.equals("HONOR", ignoreCase = true) ||
            readSysProperty("ro.build.version.emui").isNotEmpty() ||
            readSysProperty("ro.build.version.magic").isNotEmpty() ||
            runCatching {
                val clazz = Class.forName("com.huawei.system.BuildEx")
                val osBrand = clazz.getMethod("getOsBrand").invoke(clazz)
                !osBrand?.toString().isNullOrEmpty()
            }.getOrDefault(false)

    private fun isOppoFamily(): Boolean =
        Build.MANUFACTURER.equals("OPPO", ignoreCase = true) ||
            Build.BRAND.equals("OPPO", ignoreCase = true) ||
            Build.BRAND.equals("REALME", ignoreCase = true) ||
            Build.MANUFACTURER.equals("ONEPLUS", ignoreCase = true) ||
            Build.BRAND.equals("ONEPLUS", ignoreCase = true) ||
            readSysProperty("ro.build.version.opporom").isNotEmpty() ||
            readSysProperty("ro.build.version.oplusrom").isNotEmpty()

    private fun isVivoFamily(): Boolean =
        Build.MANUFACTURER.equals("VIVO", ignoreCase = true) ||
            Build.BRAND.equals("VIVO", ignoreCase = true) ||
            Build.BRAND.equals("IQOO", ignoreCase = true) ||
            readSysProperty("ro.vivo.os.version").isNotEmpty()

    private fun isSamsungFamily(): Boolean =
        Build.MANUFACTURER.equals("SAMSUNG", ignoreCase = true) ||
            Build.BRAND.equals("SAMSUNG", ignoreCase = true)

    private fun isLenovoOrMotoFamily(): Boolean =
        Build.MANUFACTURER.equals("LENOVO", ignoreCase = true) ||
            Build.BRAND.equals("LENOVO", ignoreCase = true) ||
            Build.BRAND.equals("ZUK", ignoreCase = true) ||
            Build.MANUFACTURER.contains("MOTO", ignoreCase = true) ||
            Build.BRAND.contains("MOTO", ignoreCase = true)

    private fun isMeizuFamily(): Boolean =
        Build.MANUFACTURER.equals("MEIZU", ignoreCase = true) ||
            Build.BRAND.equals("MEIZU", ignoreCase = true) ||
            Build.DISPLAY.contains("FLYME", ignoreCase = true)

    private fun isNubiaFamily(): Boolean =
        Build.MANUFACTURER.equals("NUBIA", ignoreCase = true) ||
            Build.BRAND.equals("NUBIA", ignoreCase = true) ||
            Build.BRAND.equals("REDMAGIC", ignoreCase = true)

    private fun isAsusFamily(): Boolean =
        Build.MANUFACTURER.equals("ASUS", ignoreCase = true) ||
            Build.BRAND.equals("ASUS", ignoreCase = true)

    private fun isCoolpadFamily(context: Context): Boolean =
        Build.MANUFACTURER.contains("COOL", ignoreCase = true) ||
            Build.BRAND.contains("COOL", ignoreCase = true) ||
            isPackageInstalled(context, "com.coolpad.deviceidsupport")

    private fun isFreemeFamily(): Boolean =
        readSysProperty("ro.build.freeme.label").isNotEmpty()

    private const val HONOR_SERVICE_DESCRIPTOR = "com.hihonor.cloudservice.oaid.IOAIDService"
    private const val HONOR_CALLBACK_DESCRIPTOR = "com.hihonor.cloudservice.oaid.IOAIDCallBack"
    private const val HONOR_TX_GET_OAID = IBinder.FIRST_CALL_TRANSACTION + 1 // 2
    private const val HONOR_TX_IS_TRACK_LIMITED = IBinder.FIRST_CALL_TRANSACTION + 2 // 3

    private const val HUAWEI_OAID_PROVIDER_AUTHORITY = "com.huawei.hwid.pps.apiprovider"
    private const val HUAWEI_DESCRIPTOR = "com.uodis.opendevice.aidl.OpenDeviceIdentifierService"
    private val HUAWEI_HMS_PACKAGES = listOf("com.huawei.hwid", "com.huawei.hwid.tv", "com.huawei.hms")

    private const val HEYTAP_DESCRIPTOR = "com.heytap.openid.IOpenID"
    private const val OPLUS_DESCRIPTOR = "com.oplus.stdid.IStdID"
    private const val SAMSUNG_DESCRIPTOR = "com.samsung.android.deviceidservice.IDeviceIdService"
    private const val LENOVO_DESCRIPTOR = "com.zui.deviceidservice.IDeviceidInterface"
    private const val ASUS_DESCRIPTOR = "com.asus.msa.SupplementaryDID.IDidAidlInterface"
    private const val COOLPAD_DESCRIPTOR = "com.coolpad.deviceidsupport.IDeviceIdManager"
    private const val FREEME_DESCRIPTOR = "com.android.creator.IdsSupplier"
    private const val MSA_DESCRIPTOR = "com.bun.lib.MsaIdInterface"
}
