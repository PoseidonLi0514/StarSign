/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.data.settings

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import io.starsign.app.api.ChaoxingDeviceInfoHelper
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.Preferences
import io.starsign.app.entity.ChaoxingClientInfo

/**
 * 统一封装应用主题、偏好开关与设置页本地持久化操作，避免页面直接操作 Proto Builder。
 */
class SettingsRepository(
    private val store: DataStore<ChaoxingSignFakerDataStore>
) {
    val preferences: Flow<AppPreferences> =
        store.data.map { it.preferences.toAppPreferences() }.distinctUntilChanged()

    suspend fun readSnapshot(): ChaoxingSignFakerDataStore = store.data.first()

    suspend fun setUseDynamicColor(isEnabled: Boolean) {
        updatePreferences { setIsUseDynamicColor(isEnabled) }
    }

    /**
     * 设置自定义主题种子色；传入 null 表示恢复 StarSign 默认星空金紫主题。
     * 手动选择主题色时自动关闭系统动态取色，确保所选颜色立即生效。
     */
    suspend fun setCustomThemeSeedColor(argb: Int?) {
        val normalized = argb?.let { it or 0xFF000000.toInt() } ?: 0
        updatePreferences {
            setCustomThemeSeedColorArgb(normalized)
            setIsUseDynamicColor(false)
        }
    }

    suspend fun setCustomBackgroundImagePath(relativePath: String) {
        updatePreferences {
            setCustomBackgroundImagePath(relativePath.trim())
        }
    }

    suspend fun setCustomBackgroundScrimAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(MIN_BACKGROUND_SCRIM_ALPHA, MAX_BACKGROUND_SCRIM_ALPHA)
        updatePreferences {
            setCustomBackgroundScrimAlpha(clamped)
        }
    }

    suspend fun setCustomBackgroundBlurDp(blurDp: Float) {
        val clamped = blurDp.coerceIn(0f, MAX_BACKGROUND_BLUR_DP)
        updatePreferences {
            setCustomBackgroundBlurDp(clamped)
        }
    }

    /**
     * 恢复默认纯色背景：清空背景图路径并复位遮罩与模糊参数，便于下次换图从均衡默认值起步。
     */
    suspend fun clearCustomBackground() {
        updatePreferences {
            clearCustomBackgroundImagePath()
            setCustomBackgroundScrimAlpha(DEFAULT_BACKGROUND_SCRIM_ALPHA)
            setCustomBackgroundBlurDp(0f)
        }
    }

    suspend fun setAutoCheckUpdateEnabled(isEnabled: Boolean) {
        updatePreferences { setIsDisableAutoCheckUpdate(!isEnabled) }
    }

    suspend fun setIgnoreConsistentDeviceCodeComponents(isIgnored: Boolean) {
        updatePreferences { setIsIgnoreAllConsistentDeviceCodeComponents(isIgnored) }
    }

    suspend fun setAllowExternalProviderFetchInformation(isAllowed: Boolean) {
        updatePreferences { setIsAllowExternalProviderFetchInformation(isAllowed) }
    }

    suspend fun setDevelopedMode(isEnabled: Boolean) {
        updatePreferences { setIsDevelopedMode(isEnabled) }
    }

    suspend fun setAlwaysForceSign(isEnabled: Boolean) {
        updatePreferences { setAlwaysForceSign(isEnabled) }
    }

    suspend fun setDiagnosticLogUploadEnabled(isEnabled: Boolean) {
        updatePreferences { setIsDisableDiagnosticLogUpload(!isEnabled) }
    }

    suspend fun setDiagnosticDeviceAlias(alias: String) {
        val normalized = alias.trim().take(32)
        updatePreferences { setDiagnosticDeviceAlias(normalized) }
    }

    suspend fun ensureDiagnosticInstallId(generator: () -> String): String {
        var resolved = ""
        store.updateData { current ->
            val existing = current.preferences.diagnosticInstallId
            if (existing.isNotBlank()) {
                resolved = existing
                current
            } else {
                resolved = generator()
                val updatedPreferences = current.preferences.toBuilder()
                    .setDiagnosticInstallId(resolved)
                    .build()
                current.toBuilder().setPreferences(updatedPreferences).build()
            }
        }
        return resolved
    }

    suspend fun incrementDiagnosticAliasPromptCount(): Int {
        var nextCount = 0
        store.updateData { current ->
            nextCount = current.preferences.diagnosticAliasPromptCount + 1
            val updatedPreferences = current.preferences.toBuilder()
                .setDiagnosticAliasPromptCount(nextCount)
                .build()
            current.toBuilder().setPreferences(updatedPreferences).build()
        }
        return nextCount
    }

    suspend fun setCustomizedClient(
        userAgentPreference: String,
        packageNamePreference: String
    ): ChaoxingClientInfo {
        updatePreferences {
            setCustomizedUserAgent(userAgentPreference)
            setCustomizedPackageName(packageNamePreference)
        }
        return ChaoxingClientInfo.resolve(userAgentPreference, packageNamePreference)
    }

    suspend fun setTermsAgreed(isAgreed: Boolean) {
        store.updateData { current ->
            if (current.agreeTerms == isAgreed) {
                current
            } else {
                current.toBuilder().setAgreeTerms(isAgreed).build()
            }
        }
    }

    suspend fun clearLoginSession() {
        store.updateData { current ->
            current.toBuilder().clearLoginSession().build()
        }
        ChaoxingDeviceInfoHelper.invalidateLocalDeviceCodeResolution()
    }

    suspend fun clearLearntTooltips() {
        store.updateData { current ->
            current.toBuilder().clearLearntTooltips().build()
        }
    }

    private suspend fun updatePreferences(transform: Preferences.Builder.() -> Unit) {
        store.updateData { current ->
            val updatedPreferences = current.preferences.toBuilder().apply(transform).build()
            current.toBuilder().setPreferences(updatedPreferences).build()
        }
    }
}
