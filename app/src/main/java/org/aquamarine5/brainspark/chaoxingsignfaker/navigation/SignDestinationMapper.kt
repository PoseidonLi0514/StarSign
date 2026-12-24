/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.navigation

import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingSignHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignActivityEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignTarget
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignType
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.SignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.GestureSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.GetLocationDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.PasswordSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.PhotoSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.QRCodeSignDestination

/**
 * 导航层边界转换：在纯业务签到输入 [ChaoxingSignTarget] / [ChaoxingSignInput] 与各签到页面 Destination 间互转，
 * 使底层 api 与 signer 不再直接引用任何 screen 路由类。
 */
fun ChaoxingSignTarget.toSignDestination(): SignDestination = when (type) {
    ChaoxingSignType.PASSWORD -> PasswordSignDestination(
        activeId = input.activeId,
        classId = input.classId,
        courseId = input.courseId,
        extContent = input.extContent,
        startTime = input.startTime,
        endTime = input.endTime,
        isLate = input.isLate,
        isCloneSession = input.isCloneSession,
        isOldSignVersion = input.isOldSignVersion,
        chatId = input.chatId
    )

    ChaoxingSignType.LOCATION -> GetLocationDestination(
        activeId = input.activeId,
        classId = input.classId,
        courseId = input.courseId,
        extContent = input.extContent,
        startTime = input.startTime,
        endTime = input.endTime,
        isLate = input.isLate,
        isCloneSession = input.isCloneSession,
        isOldSignVersion = input.isOldSignVersion,
        chatId = input.chatId
    )

    ChaoxingSignType.QRCODE -> QRCodeSignDestination(
        activeId = input.activeId,
        classId = input.classId,
        courseId = input.courseId,
        extContent = input.extContent,
        startTime = input.startTime,
        endTime = input.endTime,
        isLate = input.isLate,
        isCloneSession = input.isCloneSession,
        staticQRCode = input.staticQRCode,
        isOldSignVersion = input.isOldSignVersion,
        chatId = input.chatId
    )

    ChaoxingSignType.PHOTO -> PhotoSignDestination(
        activeId = input.activeId,
        classId = input.classId,
        courseId = input.courseId,
        extContent = input.extContent,
        startTime = input.startTime,
        endTime = input.endTime,
        isLate = input.isLate,
        isCloneSession = input.isCloneSession,
        isOldSignVersion = input.isOldSignVersion,
        chatId = input.chatId
    )

    ChaoxingSignType.GESTURE -> GestureSignDestination(
        activeId = input.activeId,
        classId = input.classId,
        courseId = input.courseId,
        extContent = input.extContent,
        startTime = input.startTime,
        endTime = input.endTime,
        isLate = input.isLate,
        isCloneSession = input.isCloneSession,
        isOldSignVersion = input.isOldSignVersion,
        chatId = input.chatId
    )
}

fun ChaoxingSignActivityEntity.toSignDestinationOrNull(
    isLate: Boolean = false,
    isCloneSession: Boolean = false
): SignDestination? =
    ChaoxingSignHelper.buildSignTarget(
        activity = this,
        isLate = isLate,
        isCloneSession = isCloneSession
    )?.toSignDestination()

fun GestureSignDestination.toSignInput(): ChaoxingSignInput = ChaoxingSignInput(
    activeId = activeId,
    classId = classId,
    courseId = courseId,
    extContent = extContent,
    startTime = startTime,
    endTime = endTime,
    isLate = isLate,
    isCloneSession = isCloneSession,
    isOldSignVersion = isOldSignVersion,
    chatId = chatId
)

fun GetLocationDestination.toSignInput(): ChaoxingSignInput = ChaoxingSignInput(
    activeId = activeId,
    classId = classId,
    courseId = courseId,
    extContent = extContent,
    startTime = startTime,
    endTime = endTime,
    isLate = isLate,
    isCloneSession = isCloneSession,
    isOldSignVersion = isOldSignVersion,
    chatId = chatId
)

fun PasswordSignDestination.toSignInput(): ChaoxingSignInput = ChaoxingSignInput(
    activeId = activeId,
    classId = classId,
    courseId = courseId,
    extContent = extContent,
    startTime = startTime,
    endTime = endTime,
    isLate = isLate,
    isCloneSession = isCloneSession,
    isOldSignVersion = isOldSignVersion,
    chatId = chatId
)

fun PhotoSignDestination.toSignInput(): ChaoxingSignInput = ChaoxingSignInput(
    activeId = activeId,
    classId = classId,
    courseId = courseId,
    extContent = extContent,
    startTime = startTime,
    endTime = endTime,
    isLate = isLate,
    isCloneSession = isCloneSession,
    isOldSignVersion = isOldSignVersion,
    chatId = chatId
)

fun QRCodeSignDestination.toSignInput(): ChaoxingSignInput = ChaoxingSignInput(
    activeId = activeId,
    classId = classId,
    courseId = courseId,
    extContent = extContent,
    startTime = startTime,
    endTime = endTime,
    isLate = isLate,
    isCloneSession = isCloneSession,
    isOldSignVersion = isOldSignVersion,
    chatId = chatId,
    staticQRCode = staticQRCode
)
