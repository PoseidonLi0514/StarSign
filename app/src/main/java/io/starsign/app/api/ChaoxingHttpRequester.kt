/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.api

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import io.starsign.app.api.ChaoxingOtherUserHelper.getSessionPuid
import io.starsign.app.datastore.ChaoxingLoginSession
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.logging.DiagnosticLevel
import io.starsign.app.logging.DiagnosticLogSanitizer
import io.starsign.app.logging.DiagnosticLogger
import io.starsign.app.utilities.SignRouteDebugLogger
import io.starsign.app.utilities.UaHeaderDebugLogger
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.logUnexpectedError
import java.util.Locale
import java.util.concurrent.TimeUnit

open class ChaoxingHttpRequester internal constructor(
    val okHttpClient: OkHttpClient,
    val phoneNumber: String,
    val name: String,
    val puid: Int,
    @Volatile var deviceCode: String,
    initialConfiguredFid: Int,
    internal val otherUserSession: ChaoxingOtherUserSession? = null,
    internal val sessionUniqueId: String,
    internal val sessionDeviceModel: String,
    internal val virtualDeviceProfile: ChaoxingDeviceInfoHelper.VirtualDeviceProfile? = null,
) {
    val userAgent: String
        get() = ChaoxingClientConfig.current.resolveUserAgent(
            sessionUniqueId,
            sessionDeviceModel,
            virtualDeviceProfile
        )

    val webViewUserAgent: String
        get() = ChaoxingClientConfig.current.resolveWebViewUserAgent(
            sessionUniqueId,
            sessionDeviceModel,
            virtualDeviceProfile
        )

    private val _configuredFidFlow = MutableStateFlow(initialConfiguredFid)
    val configuredFidFlow: StateFlow<Int> = _configuredFidFlow.asStateFlow()

    var configuredFid: Int
        get() = _configuredFidFlow.value
        protected set(value) {
            _configuredFidFlow.value = value
        }

    var storageCloudToken: String? = null

    private val ownerLabel: String =
        if (otherUserSession != null) {
            "other(${SignRouteDebugLogger.maskPhoneNumber(phoneNumber)})"
        } else {
            "self(${SignRouteDebugLogger.maskPhoneNumber(phoneNumber)})"
        }

    private val routedHttpClient: OkHttpClient by lazy {
        if (okHttpClient.interceptors.any { it is ChaoxingSignRoute }) okHttpClient
        else okHttpClient.newBuilder().addInterceptor(
            ChaoxingSignRoute(
                ownerLabel = ownerLabel,
                poolId = SignRouteDebugLogger.poolIdOf(okHttpClient.connectionPool)
            )
        ).build()
    }

    fun newCall(request: Request): Call = routedHttpClient.newCall(request)

    fun evictConnections(reason: String) {
        evictOkHttpClient(okHttpClient, ownerLabel, reason)
    }

    suspend fun reLogin(context: Context): Boolean {
        val dataStore = context.chaoxingDataStore.data.first()
        return runCatching {
            if (dataStore.loginSession.phoneNumber == phoneNumber) {
                val loginSession = dataStore.loginSession
                if (loginSession.phoneNumber.isNullOrEmpty() ||
                    loginSession.password.isNullOrEmpty()
                ) return false
                ChaoxingHttpClient.login(
                    okHttpClient,
                    loginSession.phoneNumber,
                    loginSession.password,
                    context,
                    isEncryptedPassword = true
                )
            } else {
                val session = dataStore.otherUsersList.firstOrNull {
                    it.phoneNumber == phoneNumber
                } ?: return false
                ChaoxingHttpClient.reLoginFromOtherSession(okHttpClient, context, session)
            }
            true
        }.getOrElse { throwable ->
            if (throwable is CancellationException) throw throwable
            throwable.logUnexpectedError()
            false
        }
    }

    suspend fun toChaoxingHttpClient(context: Context): ChaoxingHttpClient {
        val (userEntity, puid) = ChaoxingHttpClient.getInfoWithIdentity(
            okHttpClient,
            context,
            phoneNumber,
            otherUserSession,
            virtualDeviceProfile = virtualDeviceProfile,
        )
        val effectiveConfiguredFid = configuredFid.takeIf { fid ->
            userEntity.fidList.any { school -> school.first == fid }
        } ?: userEntity.fidList.first().first
        if (otherUserSession != null) {
            if (!otherUserSession.hasConfiguredFid() || otherUserSession.configuredFid != effectiveConfiguredFid) {
                context.chaoxingDataStore.updateData { dataStore ->
                    dataStore.toBuilder().apply {
                        otherUsersList.indexOfFirst { it.phoneNumber == phoneNumber }
                            .takeIf { it >= 0 }?.let { index ->
                                setOtherUsers(
                                    index,
                                    getOtherUsers(index).toBuilder()
                                        .setConfiguredFid(effectiveConfiguredFid)
                                        .build()
                                )
                            }
                    }.build()
                }
            }
        } else {
            context.chaoxingDataStore.updateData { dataStore ->
                dataStore.toBuilder().apply {
                    if (!loginSession.hasConfiguredFid() || loginSession.configuredFid != effectiveConfiguredFid) {
                        setLoginSession(
                            loginSession.toBuilder()
                                .setConfiguredFid(effectiveConfiguredFid)
                                .build()
                        )
                    }
                }.build()
            }
        }
        return ChaoxingHttpClient(
            userEntity = userEntity,
            name = userEntity.name,
            puid = puid,
            deviceCode = deviceCode,
            initialConfiguredFid = effectiveConfiguredFid,
            okHttpClient = okHttpClient,
            sessionUniqueId = sessionUniqueId,
            sessionDeviceModel = sessionDeviceModel,
            virtualDeviceProfile = virtualDeviceProfile,
        )
    }

    internal enum class RequestHeaderProfile {
        NATIVE,
        WEBVIEW_PAGE,
        WEBVIEW_AJAX,
        WEBVIEW_SUBRESOURCE
    }

    companion object {
        private const val HOST_CAPTCHA = "captcha.chaoxing.com"
        private const val HOST_CAPTCHA_PREFIX = "captcha-"
        private const val HOST_CHAOXING_SUFFIX = ".chaoxing.com"
        private const val HEADER_ACCEPT_LANGUAGE_WEBVIEW = "zh-CN,zh;q=0.9,en-US;q=0.8,en;q=0.7"
        private const val HEADER_ORIGIN_MOBILELEARN = "https://mobilelearn.chaoxing.com"
        private val WEBVIEW_PAGE_PATHS = setOf(
            "/newsign/preSign",
            "/widget/sign/e",
            "/sign/preStuSign"
        )
        private val WEBVIEW_AJAX_PATHS = setOf(
            "/pptSign/stuSignajax",
            "/sign/stuSignajax",
            "/pptSign/analysis",
            "/pptSign/analysis2",
            "/newsign/signDetail",
            "/widget/sign/pcStuSignController/checkSignCode",
            "/pptSign/check-face-result"
        )
        private val sharedDispatcher: Dispatcher by lazy { Dispatcher() }

        internal fun classifyRequestHeaderProfile(url: HttpUrl): RequestHeaderProfile {
            val host = url.host.lowercase(Locale.US)
            val path = url.encodedPath
            if (host == HOST_CAPTCHA ||
                (host.startsWith(HOST_CAPTCHA_PREFIX) && host.endsWith(HOST_CHAOXING_SUFFIX))
            ) {
                return RequestHeaderProfile.WEBVIEW_SUBRESOURCE
            }
            if (host == ChaoxingSignRoute.HOST_ORIGIN || host == ChaoxingSignRoute.HOST_DATA_XXT) {
                if (path.startsWith("/v2/apis/")) {
                    return RequestHeaderProfile.NATIVE
                }
                if (path in WEBVIEW_PAGE_PATHS) {
                    return RequestHeaderProfile.WEBVIEW_PAGE
                }
                if (path in WEBVIEW_AJAX_PATHS) {
                    return RequestHeaderProfile.WEBVIEW_AJAX
                }
            }
            return RequestHeaderProfile.NATIVE
        }

        private fun classifyDiagnosticHttpSubCategory(url: HttpUrl): String {
            val host = url.host.lowercase()
            val path = url.encodedPath.lowercase()
            return when {
                host.contains("captcha") || path.contains("captcha") -> "http.captcha"
                path.contains("sign") || path.contains("analysis") -> "http.sign"
                path.contains("active") || path.contains("pptactive") -> "http.activity"
                path.contains("course") || path.contains("class") -> "http.course"
                path.contains("login") || path.contains("userinfo") || host.contains("passport") -> "http.login"
                path.contains("curriculum") || path.contains("lesson") -> "http.lesson"
                path.contains("face") -> "http.face"
                path.contains("pan") || path.contains("cloud") || path.contains("upload") -> "http.cloud"
                host.contains("easemob") || path.contains("chat") || path.contains("group") -> "http.im"
                else -> "http.other"
            }
        }

        internal fun createIsolatedOkHttpClient(
            ownerLabel: String,
            maxIdleConnections: Int = 6,
            keepAliveDurationSeconds: Long = 60L,
            isAddSignRoute: Boolean = true,
            isForceOverrideUserAgent: Boolean = false,
            webViewUserAgentProvider: (() -> String)? = null,
            packageNameProvider: () -> String = { ChaoxingClientConfig.current.packageName },
            userAgentProvider: () -> String
        ): OkHttpClient {
            val connectionPool = ConnectionPool(
                maxIdleConnections,
                keepAliveDurationSeconds,
                TimeUnit.SECONDS
            )
            val poolId = SignRouteDebugLogger.poolIdOf(connectionPool)
            val builder = OkHttpClient.Builder()
                .dispatcher(sharedDispatcher)
                .connectionPool(connectionPool)
                .cookieJar(ChaoxingHttpCookieJar())
                .eventListenerFactory(
                    SignRouteDebugLogger.createEventListenerFactory(ownerLabel, connectionPool)
                )
                .addInterceptor { chain ->
                    val request = chain.request()
                    val headerProfile = classifyRequestHeaderProfile(request.url)
                    val currentUserAgent = request.header("User-Agent")
                    val isShouldReplaceUserAgent = isForceOverrideUserAgent ||
                        currentUserAgent == null ||
                        currentUserAgent.contains("/ChaoxingStudy_", ignoreCase = true) ||
                        currentUserAgent == ChaoxingHttpClient.instance?.userAgent
                    val updatedRequest = if (!isShouldReplaceUserAgent) {
                        request
                    } else {
                        val targetUserAgent = if (headerProfile != RequestHeaderProfile.NATIVE &&
                            webViewUserAgentProvider != null
                        ) {
                            webViewUserAgentProvider()
                        } else {
                            userAgentProvider()
                        }
                        request.newBuilder().apply {
                            header("User-Agent", targetUserAgent)
                            when (headerProfile) {
                                RequestHeaderProfile.NATIVE -> Unit
                                RequestHeaderProfile.WEBVIEW_PAGE -> {
                                    if (request.header("X-Requested-With") == null) {
                                        header("X-Requested-With", packageNameProvider())
                                    }
                                    if (request.header("Accept-Language") == null) {
                                        header("Accept-Language", HEADER_ACCEPT_LANGUAGE_WEBVIEW)
                                    }
                                }

                                RequestHeaderProfile.WEBVIEW_AJAX -> {
                                    if (request.header("X-Requested-With") == null) {
                                        header("X-Requested-With", "XMLHttpRequest")
                                    }
                                    if (request.method.equals("POST", ignoreCase = true) &&
                                        request.header("Origin") == null
                                    ) {
                                        header("Origin", HEADER_ORIGIN_MOBILELEARN)
                                    }
                                    if (request.header("Accept-Language") == null) {
                                        header("Accept-Language", HEADER_ACCEPT_LANGUAGE_WEBVIEW)
                                    }
                                }

                                RequestHeaderProfile.WEBVIEW_SUBRESOURCE -> {
                                    if (request.header("Accept-Language") == null) {
                                        header("Accept-Language", HEADER_ACCEPT_LANGUAGE_WEBVIEW)
                                    }
                                }
                            }
                        }.build()
                    }
                    UaHeaderDebugLogger.logRequestHeaders(
                        ownerLabel = ownerLabel,
                        headerProfile = headerProfile.name,
                        isUaReplaced = isShouldReplaceUserAgent,
                        request = updatedRequest
                    )
                    val startNs = System.nanoTime()
                    val sanitizedUrl = DiagnosticLogSanitizer.sanitizeUrl(updatedRequest.url.toString())
                    val httpSubCategory = classifyDiagnosticHttpSubCategory(updatedRequest.url)
                    runCatching {
                        chain.proceed(updatedRequest)
                    }.onSuccess { response ->
                        val costMs = (System.nanoTime() - startNs) / 1_000_000L
                        val isErrorStatus = !response.isSuccessful
                        val bodyPreview = if (isErrorStatus) {
                            runCatching { response.peekBody(1024L).string() }.getOrDefault("")
                        } else {
                            ""
                        }
                        DiagnosticLogger.logHttp(
                            subCategory = httpSubCategory,
                            message = "${updatedRequest.method} $sanitizedUrl -> ${response.code} (${costMs}ms)",
                            level = if (isErrorStatus) DiagnosticLevel.WARN else DiagnosticLevel.DEBUG,
                            fields = buildMap {
                                put("owner", ownerLabel)
                                put("method", updatedRequest.method)
                                put("url", sanitizedUrl)
                                put("status", response.code)
                                put("costMs", costMs)
                                put("headerProfile", headerProfile.name)
                                if (bodyPreview.isNotEmpty()) {
                                    put("bodyPreview", bodyPreview)
                                }
                            }
                        )
                    }.onFailure { throwable ->
                        val costMs = (System.nanoTime() - startNs) / 1_000_000L
                        DiagnosticLogger.logHttp(
                            subCategory = "http.failure",
                            message = "${updatedRequest.method} $sanitizedUrl 失败(${costMs}ms): ${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}",
                            level = DiagnosticLevel.ERROR,
                            fields = mapOf(
                                "owner" to ownerLabel,
                                "method" to updatedRequest.method,
                                "url" to sanitizedUrl,
                                "costMs" to costMs,
                                "targetCategory" to httpSubCategory,
                                "exceptionType" to throwable.javaClass.name,
                                "exceptionMessage" to (throwable.message ?: "")
                            )
                        )
                    }.getOrThrow()
                }
                .retryOnConnectionFailure(true)
            if (isAddSignRoute) {
                builder.addInterceptor(ChaoxingSignRoute(ownerLabel = ownerLabel, poolId = poolId))
            }
            SignRouteDebugLogger.log(
                "POOL_CREATE",
                "owner=$ownerLabel pool=$poolId maxIdle=$maxIdleConnections keepAliveSec=$keepAliveDurationSeconds isRoute=$isAddSignRoute"
            )
            return builder.build()
        }

        internal fun evictOkHttpClient(
            okHttpClient: OkHttpClient,
            ownerLabel: String,
            reason: String
        ) {
            val pool = okHttpClient.connectionPool
            val poolId = SignRouteDebugLogger.poolIdOf(pool)
            val idleBefore = pool.idleConnectionCount()
            val totalBefore = pool.connectionCount()
            pool.evictAll()
            SignRouteDebugLogger.log(
                "POOL_EVICT",
                "owner=$ownerLabel pool=$poolId reason=$reason idleBefore=$idleBefore totalBefore=$totalBefore"
            )
        }

        private suspend fun ChaoxingOtherUserSession.resolveDeviceCode(context: Context): String =
            ChaoxingDeviceInfoHelper.getOrRandomDeviceCode(context, phoneNumber)

        private suspend fun resolveOtherUserIdentity(
            okHttpClient: OkHttpClient,
            session: ChaoxingOtherUserSession,
            context: Context,
            virtualDeviceProfile: ChaoxingDeviceInfoHelper.VirtualDeviceProfile,
        ): Pair<Int, Int> {
            val cachedPuid = session.getSessionPuid(context)
            if (cachedPuid != null && session.hasConfiguredFid()) {
                return cachedPuid to session.configuredFid
            }
            val (userEntity, freshPuid) = ChaoxingHttpClient.getInfoWithIdentity(
                okHttpClient,
                context,
                session.phoneNumber,
                session,
                virtualDeviceProfile = virtualDeviceProfile,
            )
            val effectiveFid = session.configuredFid.takeIf { fid ->
                session.hasConfiguredFid() && userEntity.fidList.any { it.first == fid }
            } ?: userEntity.fidList.first().first
            if (!session.hasConfiguredFid() || session.configuredFid != effectiveFid) {
                context.chaoxingDataStore.updateData { dataStore ->
                    dataStore.toBuilder().apply {
                        otherUsersList.indexOfFirst { it.phoneNumber == session.phoneNumber }
                            .takeIf { it >= 0 }?.let { index ->
                                setOtherUsers(
                                    index,
                                    getOtherUsers(index).toBuilder()
                                        .setConfiguredFid(effectiveFid)
                                        .setPuid(freshPuid)
                                        .build()
                                )
                            }
                    }.build()
                }
            }
            return freshPuid to effectiveFid
        }

        private suspend fun resolveLoginIdentity(
            okHttpClient: OkHttpClient,
            session: ChaoxingLoginSession,
            context: Context,
            virtualDeviceProfile: ChaoxingDeviceInfoHelper.VirtualDeviceProfile? = null
        ): Pair<Int, Int> {
            if (session.hasPuid() && session.hasConfiguredFid()) {
                return session.puid to session.configuredFid
            }
            val (userEntity, freshPuid) = ChaoxingHttpClient.getInfoWithIdentity(
                okHttpClient,
                context,
                session.phoneNumber,
                null,
                virtualDeviceProfile = virtualDeviceProfile
            )
            val effectiveFid = session.configuredFid.takeIf { fid ->
                session.hasConfiguredFid() && userEntity.fidList.any { it.first == fid }
            } ?: userEntity.fidList.first().first
            if (!session.hasConfiguredFid() || session.configuredFid != effectiveFid) {
                context.chaoxingDataStore.updateData { dataStore ->
                    dataStore.toBuilder().apply {
                        setLoginSession(
                            loginSession.toBuilder()
                                .setConfiguredFid(effectiveFid)
                                .build()
                        )
                    }.build()
                }
            }
            return freshPuid to effectiveFid
        }

        suspend fun loadFromOtherSession(
            session: ChaoxingOtherUserSession,
            context: Context,
        ): ChaoxingHttpRequester {
            val sessionUniqueId =
                ChaoxingDeviceInfoHelper.getOrRandomUniqueId(context, session.phoneNumber)
            val sessionDeviceModel =
                ChaoxingDeviceInfoHelper.getOrRandomDeviceModel(context, session.phoneNumber)
            val virtualDeviceProfile = ChaoxingDeviceInfoHelper.createVirtualDeviceProfile(
                session.phoneNumber,
                sessionUniqueId,
                sessionDeviceModel
            )
            val ownerLabel = "other(${SignRouteDebugLogger.maskPhoneNumber(session.phoneNumber)})"
            UaHeaderDebugLogger.logProfileLoaded(
                ownerLabel = ownerLabel,
                source = "loadFromOtherSession",
                uniqueId = sessionUniqueId,
                deviceModel = sessionDeviceModel,
                virtualDeviceProfile = virtualDeviceProfile,
                nativeUa = ChaoxingClientConfig.current.resolveUserAgent(
                    sessionUniqueId,
                    sessionDeviceModel,
                    virtualDeviceProfile
                ),
                webViewUa = ChaoxingClientConfig.current.resolveWebViewUserAgent(
                    sessionUniqueId,
                    sessionDeviceModel,
                    virtualDeviceProfile
                )
            )
            val okHttpClient = createIsolatedOkHttpClient(
                ownerLabel = ownerLabel,
                maxIdleConnections = 6,
                keepAliveDurationSeconds = 60L,
                isAddSignRoute = true,
                isForceOverrideUserAgent = false,
                webViewUserAgentProvider = {
                    ChaoxingClientConfig.current.resolveWebViewUserAgent(
                        sessionUniqueId,
                        sessionDeviceModel,
                        virtualDeviceProfile
                    )
                }
            ) {
                ChaoxingClientConfig.current.resolveUserAgent(
                    sessionUniqueId,
                    sessionDeviceModel,
                    virtualDeviceProfile
                )
            }.apply {
                cookieJar.saveFromResponse(
                    HttpUrl.Builder().scheme("https").host("chaoxing.com")
                        .encodedPath("/fanyalogin").build(),
                    session.cookiesList.map {
                        Cookie.Builder()
                            .value(it.value)
                            .name(it.name)
                            .domain(it.host)
                            .build()
                    }
                )
            }
            val (resolvedPuid, resolvedFid) = resolveOtherUserIdentity(
                okHttpClient,
                session,
                context,
                virtualDeviceProfile
            )
            return ChaoxingHttpRequester(
                okHttpClient,
                session.phoneNumber,
                session.name,
                resolvedPuid,
                session.resolveDeviceCode(context),
                resolvedFid,
                session,
                sessionUniqueId,
                sessionDeviceModel,
                virtualDeviceProfile,
            )
        }

        suspend fun loadFromDataStore(
            dataStore: ChaoxingSignFakerDataStore,
            context: Context,
        ): ChaoxingHttpRequester {
            val session = dataStore.loginSession
            val sessionUniqueId = session.phoneNumber.takeIf { it.isNotEmpty() }
                ?.let { ChaoxingDeviceInfoHelper.getOrRandomUniqueId(context, it) }
                .orEmpty()
            val virtualDeviceProfile = ChaoxingDeviceInfoHelper.resolveLocalVirtualDeviceProfile(
                session.phoneNumber,
                sessionUniqueId
            )
            val sessionDeviceModel =
                virtualDeviceProfile?.model ?: ChaoxingDeviceInfoHelper.localDeviceModel()
            val ownerLabel = "self(${SignRouteDebugLogger.maskPhoneNumber(session.phoneNumber)})"
            UaHeaderDebugLogger.logProfileLoaded(
                ownerLabel = ownerLabel,
                source = "loadFromDataStore",
                uniqueId = sessionUniqueId,
                deviceModel = sessionDeviceModel,
                virtualDeviceProfile = virtualDeviceProfile,
                nativeUa = ChaoxingClientConfig.current.resolveUserAgent(
                    sessionUniqueId,
                    sessionDeviceModel,
                    virtualDeviceProfile
                ),
                webViewUa = ChaoxingClientConfig.current.resolveWebViewUserAgent(
                    sessionUniqueId,
                    sessionDeviceModel,
                    virtualDeviceProfile
                )
            )
            val okHttpClient = createIsolatedOkHttpClient(
                ownerLabel = ownerLabel,
                maxIdleConnections = 5,
                keepAliveDurationSeconds = 120L,
                isAddSignRoute = true,
                isForceOverrideUserAgent = false,
                webViewUserAgentProvider = {
                    ChaoxingClientConfig.current.resolveWebViewUserAgent(
                        sessionUniqueId,
                        sessionDeviceModel,
                        virtualDeviceProfile
                    )
                }
            ) {
                ChaoxingClientConfig.current.resolveUserAgent(
                    sessionUniqueId,
                    sessionDeviceModel,
                    virtualDeviceProfile
                )
            }.apply {
                cookieJar.saveFromResponse(
                    HttpUrl.Builder().scheme("https").host("chaoxing.com")
                        .encodedPath("/fanyalogin").build(),
                    session.cookiesList.map { cookie ->
                        Cookie.Builder()
                            .name(cookie.name)
                            .value(cookie.value)
                            .domain(cookie.host)
                            .build()
                    }
                )
            }
            val (resolvedPuid, resolvedFid) = resolveLoginIdentity(
                okHttpClient,
                session,
                context,
                virtualDeviceProfile
            )
            return ChaoxingHttpRequester(
                okHttpClient,
                session.phoneNumber,
                session.name,
                resolvedPuid,
                ChaoxingDeviceInfoHelper.getCachedLocalMachineDeviceCode(context),
                resolvedFid,
                sessionUniqueId = sessionUniqueId,
                sessionDeviceModel = sessionDeviceModel,
                virtualDeviceProfile = virtualDeviceProfile,
            )
        }
    }
}
