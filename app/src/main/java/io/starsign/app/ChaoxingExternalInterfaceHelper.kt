/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app

import android.content.Intent
import kotlinx.serialization.Serializable
import io.starsign.app.entity.SignDestination
import io.starsign.app.screen.GestureSignDestination
import io.starsign.app.screen.GetLocationDestination
import io.starsign.app.screen.PasswordSignDestination
import io.starsign.app.screen.PhotoSignDestination
import io.starsign.app.screen.QRCodeSignDestination

@Serializable
data class ExternalSignRequest(
    val classId: Int?,
    val courseId: Long?,
    val fid: Int?,
    val activeId: Long?,
    val signType: String?,
    val courseName: String?
)

fun Intent.parseExternalSignRequest(): ExternalSignRequest? =
    if (action != ExternalSignEntry.ACTION_OPEN_SIGN) null
    else ExternalSignRequest(
        classId = if (hasExtra("classId")) getIntExtra("classId", 0) else null,
        courseId = if (hasExtra("courseId")) getLongExtra("courseId", 0L) else null,
        fid = if (hasExtra("fid")) getIntExtra("fid", 0) else null,
        activeId = if (hasExtra("activeId")) getLongExtra("activeId", 0L) else null,
        signType = getStringExtra("signType")?.takeIf { it.isNotBlank() },
        courseName = getStringExtra("courseName")?.takeIf { it.isNotBlank() }
    )

fun Intent.isOpenSettingToAllowExternalQueryPermission(): Boolean =
    action == ExternalSettingEntry.ACTION_OPEN_SETTING_TO_ALLOW_EXTERNAL_QUERY_PERMISSION

object ExternalSettingEntry {
    const val ACTION_OPEN_SETTING_TO_ALLOW_EXTERNAL_QUERY_PERMISSION =
        "${BuildConfig.APPLICATION_ID}.action.OPEN_SETTING_TO_ALLOW_EXTERNAL_QUERY_PERMISSION"
}

object ExternalSignEntry {
    const val ACTION_OPEN_SIGN =
        "${BuildConfig.APPLICATION_ID}.action.OPEN_SIGN"

    fun destinationOf(
        activeId: Long,
        classId: Int,
        courseId: Long,
        signType: String
    ): SignDestination? =
        when (signType.lowercase()) {
            "gesture" -> GestureSignDestination(
                activeId, classId, courseId, "", null, null, isLate = false, isCloneSession = false
            )

            "location" -> GetLocationDestination(
                activeId, classId, courseId, "", null, null, isLate = false, isCloneSession = false
            )

            "password" -> PasswordSignDestination(
                activeId, classId, courseId, "", null, null, isLate = false, isCloneSession = false
            )

            "photo" -> PhotoSignDestination(
                activeId, classId, courseId, "", null, null, isLate = false, isCloneSession = false
            )

            "qrcode" -> QRCodeSignDestination(
                activeId, classId, courseId, "", null, null, isLate = false, isCloneSession = false
            )

            else -> null
        }
}
