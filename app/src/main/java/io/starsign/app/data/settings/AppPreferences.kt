/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.data.settings

import io.starsign.app.datastore.Preferences

const val DEFAULT_BACKGROUND_SCRIM_ALPHA = 0.55f
const val MIN_BACKGROUND_SCRIM_ALPHA = 0.15f
const val MAX_BACKGROUND_SCRIM_ALPHA = 0.88f
const val MAX_BACKGROUND_BLUR_DP = 24f

/**
 * 应用全局偏好的只读快照，由 DataStore 派生并通过 CompositionLocal 向下分发。
 */
data class AppPreferences(
    val isUseDynamicColor: Boolean = false,
    val customThemeSeedColorArgb: Int? = null,
    val customBackgroundImagePath: String = "",
    val customBackgroundScrimAlpha: Float = DEFAULT_BACKGROUND_SCRIM_ALPHA,
    val customBackgroundBlurDp: Float = 0f,
    val isAutoCheckUpdateEnabled: Boolean = true,
    val isIgnoreAllConsistentDeviceCodeComponents: Boolean = false,
    val isAllowExternalProviderFetchInformation: Boolean = false,
    val isDevelopedMode: Boolean = false,
    val isAlwaysForceSign: Boolean = false,
    val customizedUserAgent: String = "",
    val customizedPackageName: String = "",
    val isDiagnosticLogUploadEnabled: Boolean = true,
    val diagnosticDeviceAlias: String = "",
    val diagnosticInstallId: String = "",
    val diagnosticAliasPromptCount: Int = 0
) {
    val hasCustomBackground: Boolean
        get() = customBackgroundImagePath.isNotBlank()
}

fun Preferences.toAppPreferences(): AppPreferences = AppPreferences(
    isUseDynamicColor = isUseDynamicColor,
    customThemeSeedColorArgb = customThemeSeedColorArgb
        .takeIf { it != 0 }
        ?.let { it or 0xFF000000.toInt() },
    customBackgroundImagePath = customBackgroundImagePath.trim(),
    customBackgroundScrimAlpha = if (customBackgroundScrimAlpha <= 0f) {
        DEFAULT_BACKGROUND_SCRIM_ALPHA
    } else {
        customBackgroundScrimAlpha.coerceIn(
            MIN_BACKGROUND_SCRIM_ALPHA,
            MAX_BACKGROUND_SCRIM_ALPHA
        )
    },
    customBackgroundBlurDp = customBackgroundBlurDp.coerceIn(0f, MAX_BACKGROUND_BLUR_DP),
    isAutoCheckUpdateEnabled = !isDisableAutoCheckUpdate,
    isIgnoreAllConsistentDeviceCodeComponents = isIgnoreAllConsistentDeviceCodeComponents,
    isAllowExternalProviderFetchInformation = isAllowExternalProviderFetchInformation,
    isDevelopedMode = isDevelopedMode,
    isAlwaysForceSign = alwaysForceSign,
    customizedUserAgent = customizedUserAgent,
    customizedPackageName = customizedPackageName,
    isDiagnosticLogUploadEnabled = !isDisableDiagnosticLogUpload,
    diagnosticDeviceAlias = diagnosticDeviceAlias,
    diagnosticInstallId = diagnosticInstallId,
    diagnosticAliasPromptCount = diagnosticAliasPromptCount
)
