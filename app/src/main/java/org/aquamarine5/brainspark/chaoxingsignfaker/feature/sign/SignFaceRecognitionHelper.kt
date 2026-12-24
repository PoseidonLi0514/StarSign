/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingCloudDriveHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingFaceHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpRequester
import org.aquamarine5.brainspark.chaoxingsignfaker.components.FaceRecognitionComponent
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingPredictableException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.FaceRecognitionData
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.FaceRecognitionImageStatus

/**
 * 为已选签到账号预加载本地已保存的人脸图片 objectId，返回是否仍有账号需要现拍/选图。
 */
suspend fun prepareStoredFaceRecognitionImages(
    context: Context,
    isSelf: Boolean,
    otherUserSessions: List<ChaoxingOtherUserSession?>,
    faceRecognitionData: FaceRecognitionData
): Boolean {
    val selfPhoneNumber = ChaoxingHttpClient.instance!!.phoneNumber
    val selectedPhoneNumbers = buildList {
        if (isSelf) add(selfPhoneNumber)
        addAll(otherUserSessions.filterNotNull().map { it.phoneNumber })
    }
    val storedImages = ChaoxingFaceHelper.storedFaceRecognitionImages.getValue(context)
    selectedPhoneNumbers.forEach { phoneNumber ->
        val images = storedImages[phoneNumber].orEmpty()
        val candidate = if (phoneNumber in faceRecognitionData.failedPhoneNumbers) {
            images.filter { !it.isFailureBefore && it.useCount > 0 }.randomOrNull()
        } else {
            images.randomOrNull()
        }
        candidate?.let { image ->
            faceRecognitionData.faceImageObjectIds[phoneNumber] = image.objectId
            faceRecognitionData.storedFaceImageObjectIds[phoneNumber] = image.objectId
        }
    }
    return (isSelf && selfPhoneNumber !in faceRecognitionData.faceImageObjectIds.keys) ||
        otherUserSessions.any { it != null && it.phoneNumber !in faceRecognitionData.faceImageObjectIds.keys }
}

/**
 * 获取或上传指定账号的人脸识别图片并返回云盘 objectId。
 */
suspend fun resolveOrUploadFaceImageObjectId(
    client: ChaoxingHttpRequester,
    phoneNumber: String,
    displayName: String?,
    faceRecognitionData: FaceRecognitionData
): String {
    return faceRecognitionData.faceImageObjectIds.getOrPut(phoneNumber) {
        val missingMessage = if (displayName.isNullOrBlank()) {
            "未拍摄人脸照片，无法上传"
        } else {
            "未拍摄${displayName}的人脸照片，无法上传"
        }
        val bitmap = faceRecognitionData.capturedBitmaps.remove(phoneNumber)
            ?: throw ChaoxingPredictableException(missingMessage)
        faceRecognitionData.signUsedFaceBitmaps[phoneNumber] = bitmap
        ChaoxingCloudDriveHelper.uploadImage(client, bitmap)
    }
}

@Composable
fun SignFaceCaptureOverlay(
    isVisible: Boolean,
    isSelfForSign: Boolean,
    otherUserSessions: List<ChaoxingOtherUserSession?>,
    faceRecognitionData: FaceRecognitionData,
    onCancel: () -> Unit,
    onCaptured: () -> Unit
) {
    AnimatedVisibility(
        visible = isVisible,
        enter = slideInHorizontally(
            initialOffsetX = { it },
            animationSpec = tween(300)
        ),
        exit = slideOutHorizontally(
            animationSpec = tween(400),
            targetOffsetX = { (it * 1.5).toInt() }
        ),
        modifier = Modifier.zIndex(1f)
    ) {
        BackHandler(isVisible) {
            onCancel()
        }
        val missingUsers = buildList {
            val selfClient = ChaoxingHttpClient.instance!!
            if (isSelfForSign && !faceRecognitionData.faceImageObjectIds.containsKey(selfClient.phoneNumber)) {
                add(selfClient.phoneNumber to selfClient.name)
            }
            otherUserSessions.forEach { session ->
                if (session != null && !faceRecognitionData.faceImageObjectIds.containsKey(session.phoneNumber)) {
                    add(session.phoneNumber to session.name)
                }
            }
        }
        FaceRecognitionComponent(
            signUserName = missingUsers,
            onCancel = onCancel
        ) { bitmaps, isUseProfileImage ->
            bitmaps.forEach { (phoneNumber, bitmap) ->
                faceRecognitionData.setStatus(
                    if (isUseProfileImage) {
                        FaceRecognitionImageStatus.UseProfileImage
                    } else {
                        FaceRecognitionImageStatus.NewImageAdded
                    },
                    phoneNumber,
                    otherUserSessions
                )
                faceRecognitionData.capturedBitmaps[phoneNumber] = bitmap
                if (!isUseProfileImage) {
                    faceRecognitionData.newImagePhones.add(phoneNumber)
                }
            }
            onCaptured()
        }
    }
}
