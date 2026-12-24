/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.settings

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.Preferences
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingClientInfo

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
