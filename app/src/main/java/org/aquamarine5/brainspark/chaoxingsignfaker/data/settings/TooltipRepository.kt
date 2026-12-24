/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.settings

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.first
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.LearntTooltip

/**
 * 与 datastore.proto 中 LearntTooltip 一一对应的新手引导/提示已读标识。
 */
enum class AppTooltipKey {
    CAMERA_SELECTED_FROM_GALLERY,
    CAMERA_SELECTED_MULTIPLE_IMAGES_FROM_GALLERY,
    MAP_SUPPORT_NORMAL_SATELLITE_SWITCH,
    SUPPORT_FAVORITE_LOCATION,
    QRCODE_SUPPORT_SCAN_FROM_GALLERY,
    RESTORE_LOCATION_OF_QRCODE_SIGN,
    SUPPORT_CLONE_OTHER_USER_SESSION,
    SLIDER_CAPTCHA_AUTO_RESOLVE_BY_MODEL,
    SAVE_FACE_RECOGNITION_IMAGES_TO_LOCAL,
    QRCODE_SUPPORT_KEEP_SCANNING,
    SUPPORT_CONSISTENT_DEVICE_CODE_IN_OTHER_SESSION,
    FETCH_GESTURE_SIGN_CODE_DIRECTLY
}

fun LearntTooltip.isLearnt(key: AppTooltipKey): Boolean = when (key) {
    AppTooltipKey.CAMERA_SELECTED_FROM_GALLERY -> cameraSelectedFromGallery
    AppTooltipKey.CAMERA_SELECTED_MULTIPLE_IMAGES_FROM_GALLERY ->
        cameraSelectedMultipleImagesFromGallery

    AppTooltipKey.MAP_SUPPORT_NORMAL_SATELLITE_SWITCH -> mapSupportNormalSatelliteSwitch
    AppTooltipKey.SUPPORT_FAVORITE_LOCATION -> supportFavoriteLocation
    AppTooltipKey.QRCODE_SUPPORT_SCAN_FROM_GALLERY -> qrcodeSupportScanFromGallery
    AppTooltipKey.RESTORE_LOCATION_OF_QRCODE_SIGN -> restoreLocationOfQRCodeSign
    AppTooltipKey.SUPPORT_CLONE_OTHER_USER_SESSION -> supportCloneOtherUserSession
    AppTooltipKey.SLIDER_CAPTCHA_AUTO_RESOLVE_BY_MODEL -> sliderCaptchaAutoResolveByModel
    AppTooltipKey.SAVE_FACE_RECOGNITION_IMAGES_TO_LOCAL -> saveFaceRecognitionImagesToLocal
    AppTooltipKey.QRCODE_SUPPORT_KEEP_SCANNING -> qrCodeSupportKeepScanning
    AppTooltipKey.SUPPORT_CONSISTENT_DEVICE_CODE_IN_OTHER_SESSION ->
        supportConsistentDeviceCodeInOtherSession

    AppTooltipKey.FETCH_GESTURE_SIGN_CODE_DIRECTLY -> fetchGestureSignCodeDirectly
}

/**
 * 统一封装应用内所有 LearntTooltip 提示已读状态的持久化读写，消除 UI 层直接写 DataStore。
 */
class TooltipRepository(
    private val store: DataStore<ChaoxingSignFakerDataStore>
) {
    suspend fun readLearntTooltips(): LearntTooltip {
        return store.data.first().learntTooltips
    }

    suspend fun isLearnt(key: AppTooltipKey): Boolean {
        return readLearntTooltips().isLearnt(key)
    }

    suspend fun markLearnt(vararg keys: AppTooltipKey) {
        if (keys.isEmpty()) return
        store.updateData { current ->
            val currentTooltips = current.learntTooltips
            if (keys.all { currentTooltips.isLearnt(it) }) {
                return@updateData current
            }
            val updatedTooltips = currentTooltips.toBuilder().apply {
                keys.forEach { key -> applyLearnt(key) }
            }.build()
            current.toBuilder().setLearntTooltips(updatedTooltips).build()
        }
    }

    private fun LearntTooltip.Builder.applyLearnt(key: AppTooltipKey) {
        when (key) {
            AppTooltipKey.CAMERA_SELECTED_FROM_GALLERY -> setCameraSelectedFromGallery(true)
            AppTooltipKey.CAMERA_SELECTED_MULTIPLE_IMAGES_FROM_GALLERY ->
                setCameraSelectedMultipleImagesFromGallery(true)

            AppTooltipKey.MAP_SUPPORT_NORMAL_SATELLITE_SWITCH ->
                setMapSupportNormalSatelliteSwitch(true)

            AppTooltipKey.SUPPORT_FAVORITE_LOCATION -> setSupportFavoriteLocation(true)
            AppTooltipKey.QRCODE_SUPPORT_SCAN_FROM_GALLERY -> setQrcodeSupportScanFromGallery(true)
            AppTooltipKey.RESTORE_LOCATION_OF_QRCODE_SIGN -> setRestoreLocationOfQRCodeSign(true)
            AppTooltipKey.SUPPORT_CLONE_OTHER_USER_SESSION -> setSupportCloneOtherUserSession(true)
            AppTooltipKey.SLIDER_CAPTCHA_AUTO_RESOLVE_BY_MODEL ->
                setSliderCaptchaAutoResolveByModel(true)

            AppTooltipKey.SAVE_FACE_RECOGNITION_IMAGES_TO_LOCAL ->
                setSaveFaceRecognitionImagesToLocal(true)

            AppTooltipKey.QRCODE_SUPPORT_KEEP_SCANNING -> setQrCodeSupportKeepScanning(true)
            AppTooltipKey.SUPPORT_CONSISTENT_DEVICE_CODE_IN_OTHER_SESSION ->
                setSupportConsistentDeviceCodeInOtherSession(true)

            AppTooltipKey.FETCH_GESTURE_SIGN_CODE_DIRECTLY -> setFetchGestureSignCodeDirectly(true)
        }
    }
}
