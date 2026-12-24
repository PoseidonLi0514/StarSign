/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.shell

import android.content.Context
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import com.baidu.location.LocationClient
import com.baidu.mapapi.SDKInitializer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.api.ChaoxingHttpRequesterPool
import io.starsign.app.data.settings.SettingsRepository
import io.starsign.app.logging.DiagnosticLevel
import io.starsign.app.logging.DiagnosticLogger
import io.starsign.app.screen.LoginDestination
import io.starsign.app.screen.SignGraphDestination
import io.starsign.app.screen.WelcomeDestination
import io.starsign.app.update.AppUpdateCheckResult
import io.starsign.app.update.AppUpdateManager
import io.starsign.app.update.AppUpdateManifest
import io.starsign.app.utilities.ChaoxingAnalyser
import io.starsign.app.utilities.logUnexpectedError
import java.io.File

internal const val STARTUP_CLIENT_INIT_FAILED_MESSAGE =
    "初始化客户端失败，可能是网络问题或登录过期。"

/**
 * 应用冷启动后的分支结果。
 */
sealed interface AppStartupOutcome {
    val startDestination: Any
    val errorToastMessage: String?

    data object NeedAgreement : AppStartupOutcome {
        override val startDestination: Any = WelcomeDestination
        override val errorToastMessage: String? = null
    }

    data class NeedLogin(
        val failurePhoneNumber: String? = null,
        override val errorToastMessage: String? = null
    ) : AppStartupOutcome {
        override val startDestination: Any =
            LoginDestination(failureNetworkRedirectPhoneNumber = failurePhoneNumber)
    }

    data object Ready : AppStartupOutcome {
        override val startDestination: Any = SignGraphDestination
        override val errorToastMessage: String? = null
    }
}

/**
 * 纯逻辑启动分支判定：严格保持“仅在同意条款后初始化隐私相关 SDK”的顺序。
 */
internal suspend fun resolveAppStartup(
    isTermsAgreed: Boolean,
    hasLoginSession: Boolean,
    loginPhoneNumber: String?,
    onPrivacyAgreed: () -> Unit,
    loadHttpClient: suspend () -> Unit,
    onClientLoaded: () -> Unit,
    onLoadFailure: (Throwable) -> Unit = {}
): AppStartupOutcome {
    if (isTermsAgreed) {
        onPrivacyAgreed()
    }
    if (!isTermsAgreed) {
        return AppStartupOutcome.NeedAgreement
    }
    if (!hasLoginSession) {
        return AppStartupOutcome.NeedLogin()
    }
    return runCatching {
        loadHttpClient()
    }.onSuccess {
        onClientLoaded()
    }.fold(
        onSuccess = { AppStartupOutcome.Ready },
        onFailure = { throwable ->
            if (throwable is CancellationException) throw throwable
            onLoadFailure(throwable)
            AppStartupOutcome.NeedLogin(
                failurePhoneNumber = loginPhoneNumber,
                errorToastMessage = STARTUP_CLIENT_INIT_FAILED_MESSAGE
            )
        }
    )
}

/**
 * 启动期自动更新检查与待展示结果状态：通过 Saver 同步跨配置变更持久化，避免旋转丢失检查或绕过强更弹窗。
 */
internal data class StartupAutoUpdateState(
    val isCheckCompleted: Boolean = false,
    val pendingUpdate: AppUpdateCheckResult.UpdateAvailable? = null
)

private val startupAutoUpdateJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun encodeStartupAutoUpdateState(state: StartupAutoUpdateState): List<Any?> = listOf(
    state.isCheckCompleted,
    state.pendingUpdate?.let { startupAutoUpdateJson.encodeToString(it.manifest) },
    state.pendingUpdate?.cachedApkFile?.path
)

internal fun decodeStartupAutoUpdateState(raw: List<Any?>): StartupAutoUpdateState {
    if (raw.isEmpty()) return StartupAutoUpdateState()
    val isCheckCompleted = raw[0] as? Boolean ?: false
    val manifestJson = raw.getOrNull(1) as? String
    val apkPath = raw.getOrNull(2) as? String
    if (manifestJson == null) {
        return StartupAutoUpdateState(
            isCheckCompleted = isCheckCompleted,
            pendingUpdate = null
        )
    }
    return runCatching {
        val manifest = startupAutoUpdateJson.decodeFromString<AppUpdateManifest>(manifestJson)
        val cachedApkFile = apkPath?.takeIf { it.isNotEmpty() }?.let(::File)
        StartupAutoUpdateState(
            isCheckCompleted = isCheckCompleted,
            pendingUpdate = AppUpdateCheckResult.UpdateAvailable(
                manifest = manifest,
                cachedApkFile = cachedApkFile
            )
        )
    }.getOrElse {
        // 清单反序列化异常时回落为未检查，允许重建后重新拉取而不是静默丢失更新提示。
        StartupAutoUpdateState()
    }
}

internal val StartupAutoUpdateStateSaver: Saver<StartupAutoUpdateState, Any> = listSaver(
    save = { encodeStartupAutoUpdateState(it) },
    restore = { decodeStartupAutoUpdateState(it) }
)

/**
 * 判定是否到达自动检查更新门限；检查正常完成后才由调用方置位已检查标记，确保取消重跑且重组不重复检查。
 */
internal fun shouldEnterAutoUpdateGate(
    hasCheckedAutoUpdate: Boolean,
    startDestination: Any?
): Boolean = !hasCheckedAutoUpdate &&
    startDestination != null &&
    startDestination != WelcomeDestination

/**
 * 判定是否需要向更新服务发起本次启动的自动检查请求。
 */
internal fun shouldRunAutoUpdateCheck(
    isUpdateConfigured: Boolean,
    isAutoCheckEnabled: Boolean
): Boolean = isUpdateConfigured && isAutoCheckEnabled

/**
 * 执行应用启动初始化并返回起始导航结果。
 */
internal suspend fun initializeAppStartup(
    applicationContext: Context,
    settingsRepository: SettingsRepository
): AppStartupOutcome = withContext(Dispatchers.IO) {
    val datastore = settingsRepository.readSnapshot()
    ChaoxingHttpRequesterPool.initialize(datastore.otherUsersList)
    ChaoxingFaceHelper.storedFaceRecognitionImages.setValue(
        datastore.faceRecognitionConfiguresMap.mapValues { it.value.imagesList }
    )
    AppClientConfig.bindFromPreferences(datastore.preferences)
    DiagnosticLogger.updatePreferences(
        isEnabled = !datastore.preferences.isDisableDiagnosticLogUpload,
        alias = datastore.preferences.diagnosticDeviceAlias
    )
    resolveAppStartup(
        isTermsAgreed = datastore.agreeTerms,
        hasLoginSession = datastore.hasLoginSession(),
        loginPhoneNumber = datastore.loginSession.phoneNumber,
        onPrivacyAgreed = {
            LocationClient.setAgreePrivacy(true)
            SDKInitializer.setAgreePrivacy(applicationContext, true)
        },
        loadHttpClient = {
            ChaoxingHttpClient.loadFromDataStore(datastore, applicationContext)
        },
        onClientLoaded = {
            ChaoxingAnalyser.setupStateAnalyser(datastore)
        },
        onLoadFailure = { throwable ->
            throwable.printStackTrace()
            DiagnosticLogger.logError(
                subCategory = "error.startup_client",
                message = "启动加载超星会话失败: ${throwable.message ?: throwable.javaClass.simpleName}",
                throwable = throwable
            )
        }
    ).also { outcome ->
        DiagnosticLogger.logLifecycle(
            subCategory = "lifecycle.startup",
            message = "应用冷启动分支完成 -> ${outcome.javaClass.simpleName}",
            level = if (outcome is AppStartupOutcome.NeedLogin && outcome.errorToastMessage != null) {
                DiagnosticLevel.WARN
            } else {
                DiagnosticLevel.INFO
            },
            fields = mapOf(
                "outcome" to outcome.javaClass.simpleName,
                "isTermsAgreed" to datastore.agreeTerms,
                "hasLoginSession" to datastore.hasLoginSession(),
                "otherUserCount" to datastore.otherUsersCount
            )
        )
    }
}

/**
 * 执行启动期自动更新检查的异常与取消边界：协程已取消时将 OkHttp call.cancel() 抛出的 IOException 还原为 CancellationException，
 * 避免误记错误日志或提前置位 isCheckCompleted。
 */
internal suspend fun runStartupAutoUpdateCheck(
    isUpdateConfigured: Boolean,
    readAutoCheckEnabled: suspend () -> Boolean,
    performCheck: suspend () -> AppUpdateCheckResult,
    onFailureLog: (Throwable) -> Unit = { it.logUnexpectedError("StarSignUpdate") }
): AppUpdateCheckResult.UpdateAvailable? {
    if (!isUpdateConfigured) return null
    return runCatching {
        val isAutoCheckEnabled = readAutoCheckEnabled()
        if (!shouldRunAutoUpdateCheck(isUpdateConfigured, isAutoCheckEnabled)) {
            return@runCatching null
        }
        performCheck() as? AppUpdateCheckResult.UpdateAvailable
    }.onFailure { throwable ->
        if (throwable is CancellationException) throw throwable
        currentCoroutineContext().ensureActive()
        onFailureLog(throwable)
    }.getOrNull()
}

/**
 * 沿用 AppUpdateManager 执行启动期静默更新检查。
 */
internal suspend fun checkStartupAutoUpdate(
    applicationContext: Context,
    settingsRepository: SettingsRepository
): AppUpdateCheckResult.UpdateAvailable? = runStartupAutoUpdateCheck(
    isUpdateConfigured = AppUpdateManager.isConfigured,
    readAutoCheckEnabled = {
        withContext(Dispatchers.IO) {
            !settingsRepository.readSnapshot().preferences.isDisableAutoCheckUpdate
        }
    },
    performCheck = {
        AppUpdateManager.checkForUpdate(
            context = applicationContext,
            isManual = false
        )
    }
)
