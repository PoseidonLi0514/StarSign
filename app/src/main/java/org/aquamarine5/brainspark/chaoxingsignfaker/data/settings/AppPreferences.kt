/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.settings

import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.Preferences

/**
 * 应用全局偏好的只读快照，由 DataStore 派生并通过 CompositionLocal 向下分发。
 */
data class AppPreferences(
    val isUseDynamicColor: Boolean = false,
    val isAutoCheckUpdateEnabled: Boolean = true,
    val isIgnoreAllConsistentDeviceCodeComponents: Boolean = false,
    val isAllowExternalProviderFetchInformation: Boolean = false,
    val isDevelopedMode: Boolean = false,
    val isAlwaysForceSign: Boolean = false,
    val customizedUserAgent: String = "",
    val customizedPackageName: String = ""
)

fun Preferences.toAppPreferences(): AppPreferences = AppPreferences(
    isUseDynamicColor = isUseDynamicColor,
    isAutoCheckUpdateEnabled = !isDisableAutoCheckUpdate,
    isIgnoreAllConsistentDeviceCodeComponents = isIgnoreAllConsistentDeviceCodeComponents,
    isAllowExternalProviderFetchInformation = isAllowExternalProviderFetchInformation,
    isDevelopedMode = isDevelopedMode,
    isAlwaysForceSign = alwaysForceSign,
    customizedUserAgent = customizedUserAgent,
    customizedPackageName = customizedPackageName
)
