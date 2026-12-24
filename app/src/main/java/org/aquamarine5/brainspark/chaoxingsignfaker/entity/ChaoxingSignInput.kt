/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.entity

/**
 * 底层协议与业务层通用的签到类型枚举，不耦合 Compose 页面路由或图标资源。
 */
enum class ChaoxingSignType {
    PHOTO,
    QRCODE,
    GESTURE,
    LOCATION,
    PASSWORD
}

/**
 * 不含导航路由与 UI 类型的签到活动输入参数，由导航边界转换后传入各具体 Signer。
 */
data class ChaoxingSignInput(
    val activeId: Long,
    val classId: Int,
    val courseId: Long,
    val extContent: String = "",
    val startTime: Long? = null,
    val endTime: Long? = null,
    val isLate: Boolean = false,
    val isCloneSession: Boolean = false,
    val isOldSignVersion: Boolean = false,
    val chatId: Long? = null,
    val staticQRCode: String? = null
)

/**
 * 底层协议解析出的目标签到描述，由导航层转换为具体路由 Destination。
 */
data class ChaoxingSignTarget(
    val type: ChaoxingSignType,
    val input: ChaoxingSignInput
)
