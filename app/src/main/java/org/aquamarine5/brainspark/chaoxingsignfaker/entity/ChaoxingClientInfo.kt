/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.entity

import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingDeviceInfoHelper

data class ChaoxingClientInfo(
    val identity: String,
    val packageName: String,
    val displayName: String,
    val userAgentTemplate: String,
    private val productId: String,
    private val versionName: String,
    private val versionCode: String,
    private val apiVersion: String,
    private val isAzeroth: Boolean = false,
    val isCustom: Boolean = false,
    val appVersionName: String = versionName,
) {
    val clientVersionCode: String
        get() = versionCode

    fun resolveUserAgent(
        uniqueId: String,
        deviceModel: String,
        virtualDeviceProfile: ChaoxingDeviceInfoHelper.VirtualDeviceProfile? = null
    ): String =
        if (isCustom) {
            ChaoxingDeviceInfoHelper.overrideDeviceModel(userAgentTemplate, deviceModel)
        } else {
            val resolvedModel = virtualDeviceProfile?.model ?: deviceModel
            val httpAgent = if (virtualDeviceProfile != null) {
                ChaoxingDeviceInfoHelper.virtualHttpAgent(virtualDeviceProfile)
            } else {
                userAgentTemplate.replace("{model}", resolvedModel)
            }
            ChaoxingDeviceInfoHelper.buildUserAgent(
                httpAgent = httpAgent,
                deviceModel = resolvedModel,
                packageName = packageName,
                productId = productId,
                versionName = versionName,
                versionCode = versionCode,
                apiVersion = apiVersion,
                uniqueId = uniqueId,
                isAzeroth = isAzeroth
            )
        }

    fun resolveWebViewUserAgent(
        uniqueId: String,
        deviceModel: String,
        virtualDeviceProfile: ChaoxingDeviceInfoHelper.VirtualDeviceProfile? = null
    ): String =
        if (isCustom) {
            resolveUserAgent(uniqueId, deviceModel, virtualDeviceProfile)
        } else {
            val resolvedModel = virtualDeviceProfile?.model ?: deviceModel
            val webViewAgent = if (virtualDeviceProfile != null) {
                ChaoxingDeviceInfoHelper.virtualWebViewAgent(virtualDeviceProfile)
            } else {
                ChaoxingDeviceInfoHelper.localWebViewHttpAgent(resolvedModel, uniqueId)
            }
            ChaoxingDeviceInfoHelper.buildUserAgent(
                httpAgent = webViewAgent,
                deviceModel = resolvedModel,
                packageName = packageName,
                productId = productId,
                versionName = versionName,
                versionCode = versionCode,
                apiVersion = apiVersion,
                uniqueId = uniqueId,
                isAzeroth = isAzeroth
            )
        }

    companion object {
        const val CUSTOM_IDENTITY = "@@custom"

        val DEFAULT = ChaoxingClientInfo(
            identity = "@@default",
            packageName = "com.chaoxing.mobile",
            displayName = "学习通",
            userAgentTemplate = ChaoxingDeviceInfoHelper.systemHttpAgentTemplate(),
            productId = "3",
            versionName = "6.7.5",
            versionCode = "10941",
            apiVersion = "314"
        )

        val XUEZAIXIDIAN = ChaoxingClientInfo(
            identity = "@@xuezaixidian",
            packageName = "com.chaoxing.mobile.xuezaixidian",
            displayName = "学在西电",
            userAgentTemplate = ChaoxingDeviceInfoHelper.systemHttpAgentTemplate(),
            productId = "1000149",
            versionName = "6.3.7",
            versionCode = "6012",
            apiVersion = "282",
            appVersionName = "6.5.1"
        )

        val presets: List<ChaoxingClientInfo> = listOf(XUEZAIXIDIAN, DEFAULT)

        fun fromIdentity(identity: String): ChaoxingClientInfo? {
            if (identity == CUSTOM_IDENTITY) return null
            if (identity.isBlank()) return XUEZAIXIDIAN
            return presets.firstOrNull { it.identity == identity }
        }

        fun resolve(userAgent: String, packageName: String): ChaoxingClientInfo =
            if (!ChaoxingDeviceInfoHelper.isValidUserAgent(userAgent)) XUEZAIXIDIAN
            else fromIdentity(userAgent) ?: XUEZAIXIDIAN.copy(
                identity = CUSTOM_IDENTITY,
                packageName = packageName.ifBlank { XUEZAIXIDIAN.packageName },
                displayName = "自定义 USER_AGENT",
                userAgentTemplate = userAgent,
                isCustom = true
            )
    }
}
