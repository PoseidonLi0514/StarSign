/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.entity

import androidx.compose.runtime.Immutable
import androidx.core.net.toUri
import com.google.mlkit.vision.barcode.common.Barcode
import io.starsign.app.api.ChaoxingDeviceInfoHelper
import io.starsign.app.api.ChaoxingOtherUserHelper
import java.util.Locale

@Immutable
data class ChaoxingOtherUserSharedEntity(
    val phoneNumber: String,
    val encryptedPassword: String,
    val userName: String,
    val faceObjectIds: List<String> = emptyList(),
    val deviceCode: String? = null,
    val uniqueId: String? = null,
    val deviceModel: String? = null,
) {
    companion object {
        private val SUPPORTED_SHARE_SCHEMES = setOf("starsign", "cxsignfaker", "http", "https")
        private val SHARE_URL_REGEX =
            Regex("""(?:starsign|cxsignfaker|https?)://[^\s，。、]+""", RegexOption.IGNORE_CASE)

        fun parseFromShareText(rawText: String): ChaoxingOtherUserSharedEntity? {
            val matchedUrl = SHARE_URL_REGEX.find(rawText)?.value ?: return null
            return parseFromShareUrl(matchedUrl)
        }

        fun parseFromShareUrl(rawUrl: String): ChaoxingOtherUserSharedEntity? {
            val uri = rawUrl.toUri()
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
            if (scheme !in SUPPORTED_SHARE_SCHEMES || !uri.isHierarchical) return null
            val phoneNumber = uri.getQueryParameter("phone") ?: return null
            val password = uri.getQueryParameter("pwd") ?: return null
            val userName = uri.getQueryParameter("name") ?: return null
            val faceObjectIds = uri.getQueryParameter("face")
                ?.split(',')
                ?.filter { it.isNotBlank() }
                ?.distinct()
                .orEmpty()
            val deviceCode = ChaoxingDeviceInfoHelper.normalizeSharedDeviceCode(
                uri.getQueryParameter("dc")
            )
            val uniqueId = uri.getQueryParameter("uid")?.takeIf { it.isNotEmpty() }
            val deviceModel = uri.getQueryParameter("dm")?.takeIf { it.isNotEmpty() }
            return ChaoxingOtherUserSharedEntity(
                phoneNumber = phoneNumber,
                encryptedPassword = password,
                userName = userName,
                faceObjectIds = faceObjectIds,
                deviceCode = deviceCode,
                uniqueId = uniqueId,
                deviceModel = deviceModel,
            )
        }

        fun parseFromQRCode(qrcode: Barcode): ChaoxingOtherUserSharedEntity {
            // 自定义 scheme（starsign://）不会被 ML Kit 识别为 TYPE_URL，需回退读取 rawValue
            val rawValue = qrcode.url?.url ?: qrcode.rawValue
            if (rawValue.isNullOrBlank() || !SHARE_URL_REGEX.containsMatchIn(rawValue)) {
                throw ChaoxingOtherUserHelper.NotAvailableQRCodeException("二维码不是一个有效的链接")
            }
            return runCatching {
                parseFromShareText(rawValue)
            }.getOrNull()
                ?: throw ChaoxingOtherUserHelper.NotAvailableQRCodeException("此二维码不能作用于添加用户")
        }
    }
}
