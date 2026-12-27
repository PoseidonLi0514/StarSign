/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.api

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.core.graphics.set
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.HttpCookie
import io.starsign.app.entity.ChaoxingImportOtherUserResultStatus
import io.starsign.app.entity.ChaoxingOtherUserSharedEntity
import io.starsign.app.entity.ImportOtherUserResult
import io.starsign.app.utilities.ChaoxingParseDataException
import io.starsign.app.utilities.SignRouteDebugLogger
import io.starsign.app.utilities.UaHeaderDebugLogger
import io.starsign.app.utilities.chaoxingDataStore

object ChaoxingOtherUserHelper {
    class NotAvailableQRCodeException(message: String, throwable: Throwable? = null) :
        ChaoxingParseDataException(message, throwable)

    class AlreadyExistedOtherUserException(message: String, throwable: Throwable? = null) :
        ChaoxingParseDataException(message, throwable)

    private suspend fun ChaoxingOtherUserSession.applySharedDeviceInfo(
        context: Context,
        sharedEntity: ChaoxingOtherUserSharedEntity,
        occupiedDeviceCodes: Set<String>
    ): ChaoxingOtherUserSession {
        val sharedDeviceCode =
            ChaoxingDeviceInfoHelper.normalizeSharedDeviceCode(sharedEntity.deviceCode)
        val sharedUniqueId = sharedEntity.uniqueId?.takeIf { it.isNotEmpty() }
        val isHasSharedEnhancedInfo =
            sharedUniqueId != null && sharedEntity.deviceModel?.isNotBlank() == true
        val sharedDeviceModel = if (isHasSharedEnhancedInfo) {
            sharedEntity.deviceModel.trim()
                .takeIf { ChaoxingDeviceInfoHelper.isValidDeviceModel(it) }
                ?: ChaoxingDeviceInfoHelper.fallbackDeviceModel(phoneNumber, sharedUniqueId)
        } else {
            null
        }
        val isSharedDeviceCodeUsable = sharedDeviceCode != null &&
                ChaoxingDeviceInfoHelper.isUsableDeviceCode(sharedDeviceCode, occupiedDeviceCodes)
        val isCurrentDeviceCodeUsable =
            ChaoxingDeviceInfoHelper.isUsableDeviceCode(deviceCode, occupiedDeviceCodes)
        val isDeviceCodeChanged = when {
            isSharedDeviceCodeUsable ->
                sharedDeviceCode != deviceCode || !isNotRandomizedDeviceCode || isDeviceCodeDuplicatedSignBefore

            !isCurrentDeviceCodeUsable -> true
            else -> false
        }
        val isDeviceInformationChanged = sharedUniqueId != null && sharedDeviceModel != null &&
                (sharedUniqueId != uniqueId || sharedDeviceModel != deviceModel || !isEnhancedDeviceInformation)
        if (!isDeviceCodeChanged && !isDeviceInformationChanged) return this
        val builder = toBuilder()
        if (isDeviceCodeChanged) {
            if (isSharedDeviceCodeUsable) {
                builder.setDeviceCode(sharedDeviceCode)
                    .setIsNotRandomizedDeviceCode(true)
                    .setIsDeviceCodeDuplicatedSignBefore(false)
            } else {
                builder.setDeviceCode(
                    ChaoxingDeviceInfoHelper.generateUniqueIdBasedDeviceCode(
                        sharedUniqueId ?: uniqueId,
                        occupiedDeviceCodes
                    )
                )
                    .setIsNotRandomizedDeviceCode(false)
            }
        }
        if (isDeviceInformationChanged) {
            builder.setUniqueId(sharedUniqueId)
                .setDeviceModel(sharedDeviceModel)
                .setIsEnhancedDeviceInformation(true)
        }
        val updatedSession = builder.build()
        context.chaoxingDataStore.updateData { datastore ->
            datastore.toBuilder().apply {
                otherUsersList.indexOfFirst { it.phoneNumber == updatedSession.phoneNumber }
                    .takeIf { it >= 0 }?.let { index -> setOtherUsers(index, updatedSession) }
            }.build()
        }
        ChaoxingHttpRequesterPool.invalidate(updatedSession.phoneNumber)
        return updatedSession
    }

    private fun getQRCodeSize(context: Context): Int {
        val displayMetrics = context.resources.displayMetrics
        val width = displayMetrics.widthPixels
        val height = displayMetrics.heightPixels
        val shorterSide = minOf(width, height)
        return (shorterSide * 0.73).toInt()
    }

    fun getQRCodeSizeDp(context: Context): Int {
        return (getQRCodeSize(context) / context.resources.displayMetrics.density).toInt()
    }

    fun checkSharedEntity(dataStore: ChaoxingSignFakerDataStore) =
        !dataStore.loginSession.password.isNullOrEmpty() && !dataStore.loginSession.phoneNumber.isNullOrEmpty()

    private fun getSharedUserEntity(dataStore: ChaoxingSignFakerDataStore): ChaoxingOtherUserSharedEntity {
        return ChaoxingOtherUserSharedEntity(
            dataStore.loginSession.phoneNumber!!,
            dataStore.loginSession.password!!,
            ChaoxingHttpClient.instance!!.name
        )
    }

    suspend fun getSharedUrl(
        context: Context,
        insertSharedEntity: ChaoxingOtherUserSharedEntity? = null,
        selectedFaceObjectIds: List<String>,
    ): String =
        withContext(Dispatchers.IO) {
            val dataStore = context.chaoxingDataStore.data.first()
            val sharedEntity = insertSharedEntity ?: getSharedUserEntity(dataStore)
            val availableFaceObjectIds =
                dataStore.faceRecognitionConfiguresMap[sharedEntity.phoneNumber]
                    ?.imagesList
                    .orEmpty()
                    .map { it.objectId }
            val faceObjectIds = selectedFaceObjectIds
                .distinct()
                .filter { it in availableFaceObjectIds }.take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
            val deviceCode =
                ChaoxingDeviceInfoHelper.normalizeSharedDeviceCode(sharedEntity.deviceCode)
                    ?: ChaoxingDeviceInfoHelper.getOrRandomDeviceCode(
                        context,
                        sharedEntity.phoneNumber
                    )
            val uniqueId = sharedEntity.uniqueId?.takeIf { it.isNotEmpty() }
                ?: ChaoxingDeviceInfoHelper.getOrRandomUniqueId(context, sharedEntity.phoneNumber)
            val deviceModel = sharedEntity.deviceModel?.trim()
                ?.takeIf { ChaoxingDeviceInfoHelper.isValidDeviceModel(it) }
                ?: ChaoxingDeviceInfoHelper.getOrRandomDeviceModel(context, sharedEntity.phoneNumber)
            "starsign://import?phone=${sharedEntity.phoneNumber}&pwd=${
                Uri.encode(sharedEntity.encryptedPassword)
            }&name=${
                Uri.encode(sharedEntity.userName)
            }&face=${faceObjectIds.joinToString(",")}&dc=${Uri.encode(deviceCode)}" +
                    "&uid=${Uri.encode(uniqueId)}&dm=${Uri.encode(deviceModel)}"
        }

    suspend fun generateQRCode(
        context: Context,
        insertSharedEntity: ChaoxingOtherUserSharedEntity? = null,
        selectedFaceObjectIds: List<String>,
    ): Bitmap = withContext(Dispatchers.Default) {
        val qrcodeSize = getQRCodeSize(context)
        val qrCode = QRCodeWriter().encode(
            getSharedUrl(context, insertSharedEntity, selectedFaceObjectIds),
            BarcodeFormat.QR_CODE,
            qrcodeSize,
            qrcodeSize,
            mapOf(
                EncodeHintType.CHARACTER_SET to "utf-8",
                EncodeHintType.MARGIN to 1,
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M
            )
        )
        return@withContext createBitmap(qrcodeSize, qrcodeSize, Bitmap.Config.RGB_565)
            .apply {
                for (x in 0 until qrcodeSize) {
                    for (y in 0 until qrcodeSize) {
                        set(x, y, (if (qrCode[x, y]) 0x000000 else 0xFFFFFF))
                    }
                }
            }
    }

    suspend fun repairOtherUserSession(
        context: Context,
        session: ChaoxingOtherUserSession,
        password: String
    ): ChaoxingOtherUserSession =
        withContext(Dispatchers.IO) {
            val sessionForLogin = session.toBuilder()
                .setUniqueId(
                    ChaoxingDeviceInfoHelper.getOrRandomUniqueId(context, session.phoneNumber)
                )
                .setDeviceModel(
                    ChaoxingDeviceInfoHelper.getOrRandomDeviceModel(context, session.phoneNumber)
                ).build()
            val virtualDeviceProfile = ChaoxingDeviceInfoHelper.createVirtualDeviceProfile(
                sessionForLogin.phoneNumber,
                sessionForLogin.uniqueId,
                sessionForLogin.deviceModel
            )
            val sessionUserAgent = ChaoxingClientConfig.current.resolveUserAgent(
                sessionForLogin.uniqueId,
                sessionForLogin.deviceModel,
                virtualDeviceProfile
            )
            val sessionWebViewUserAgent = ChaoxingClientConfig.current.resolveWebViewUserAgent(
                sessionForLogin.uniqueId,
                sessionForLogin.deviceModel,
                virtualDeviceProfile
            )
            val ownerLabel =
                "temp_pwd(${SignRouteDebugLogger.maskPhoneNumber(sessionForLogin.phoneNumber)})"
            UaHeaderDebugLogger.logProfileLoaded(
                ownerLabel = ownerLabel,
                source = "updatePassword",
                uniqueId = sessionForLogin.uniqueId,
                deviceModel = sessionForLogin.deviceModel,
                virtualDeviceProfile = virtualDeviceProfile,
                nativeUa = sessionUserAgent,
                webViewUa = sessionWebViewUserAgent
            )
            val tempOkHttpClient = ChaoxingHttpRequester.createIsolatedOkHttpClient(
                ownerLabel = ownerLabel,
                maxIdleConnections = 1,
                keepAliveDurationSeconds = 15L,
                isAddSignRoute = false,
                isForceOverrideUserAgent = true,
                webViewUserAgentProvider = { sessionWebViewUserAgent }
            ) { sessionUserAgent }

            val updateResult = runCatching {
                ChaoxingHttpClient.login(
                    tempOkHttpClient,
                    sessionForLogin.phoneNumber,
                    password,
                    context,
                    isSaveToDataStore = false,
                    isEncryptedPassword = false
                )
                val newSession = sessionForLogin.toBuilder()
                    .setPassword(password.replace(" ", "+"))
                    .setIsObsoleteSession(false)
                    .clearCookies().addAllCookies(
                        tempOkHttpClient.cookieJar.loadForRequest(
                            HttpUrl.Builder()
                                .scheme("https")
                                .host("chaoxing.com").build()
                        ).map { cookie ->
                            HttpCookie.newBuilder()
                                .setValue(cookie.value)
                                .setName(cookie.name)
                                .setHost(cookie.domain).build()
                        }
                    ).build()
                context.chaoxingDataStore.updateData { datastore ->
                    val index =
                        datastore.otherUsersList.indexOfFirst { it.phoneNumber == session.phoneNumber }
                    if (index == -1) return@updateData datastore
                    datastore.toBuilder().removeOtherUsers(index).addOtherUsers(index, newSession)
                        .build()
                }
                newSession
            }
            ChaoxingHttpRequester.evictOkHttpClient(tempOkHttpClient, ownerLabel, "temp_pwd_done")
            return@withContext updateResult.getOrThrow()
        }

    suspend fun saveOtherUser(
        context: Context,
        sharedEntity: ChaoxingOtherUserSharedEntity
    ): ImportOtherUserResult =
        withContext(Dispatchers.IO) {
            val dataStore = context.chaoxingDataStore.data.first()
            if (dataStore.loginSession.phoneNumber == sharedEntity.phoneNumber)
                throw AlreadyExistedOtherUserException("自己不能添加自己！")
            val originalSession = dataStore.otherUsersList
                .firstOrNull { it.phoneNumber == sharedEntity.phoneNumber }
            val occupiedDeviceCodes = ChaoxingDeviceInfoHelper.collectOccupiedDeviceCodes(
                dataStore,
                excludePhoneNumber = sharedEntity.phoneNumber
            )
            val existedSession = originalSession?.applySharedDeviceInfo(
                context,
                sharedEntity,
                occupiedDeviceCodes
            )
            val isDeviceInformationUpdated =
                existedSession != null && existedSession != originalSession

            suspend fun saveFaceImages(okHttpClient: OkHttpClient, phoneNumber: String) {
                if (sharedEntity.faceObjectIds.isEmpty()) return
                val configure = context.chaoxingDataStore.data.first()
                    .faceRecognitionConfiguresMap[sharedEntity.phoneNumber]
                val existingObjectIds = configure?.imagesList.orEmpty().mapTo(mutableSetOf()) {
                    it.objectId
                }
                val availableNewImageCount =
                    (ChaoxingFaceHelper.MAX_FACE_IMAGES - (configure?.imagesCount ?: 0))
                        .coerceAtLeast(0)
                var newImageCount = 0

                ChaoxingFaceHelper.sanitizeFaceObjectIds(sharedEntity.faceObjectIds)
                    .asSequence()
                    .filter { objectId ->
                        val imageFile = ChaoxingFaceHelper.getFaceImageFile(context, objectId)
                        val hasUsableLocalImage =
                            objectId in existingObjectIds && imageFile.isFile && imageFile.length() > 0L
                        when {
                            hasUsableLocalImage -> false
                            objectId in existingObjectIds -> true
                            newImageCount < availableNewImageCount -> {
                                newImageCount++
                                true
                            }

                            else -> false
                        }
                    }
                    .forEach { objectId ->
                        ChaoxingFaceHelper.saveFaceImage(
                            okHttpClient,
                            phoneNumber,
                            context,
                            objectId,
                        )
                    }
            }

            val isSessionHealthy = existedSession != null &&
                !existedSession.isObsoleteSession &&
                existedSession.cookiesCount > 0
            if (isSessionHealthy && existedSession.password == sharedEntity.encryptedPassword.replace(
                    " ",
                    "+"
                )
            ) {
                val sanitizedFaceIds = ChaoxingFaceHelper.sanitizeFaceObjectIds(sharedEntity.faceObjectIds)
                val isFaceImagesUpToDate = sanitizedFaceIds.all { localObjectId ->
                    val existsInDataStore =
                        dataStore.faceRecognitionConfiguresMap[sharedEntity.phoneNumber]
                            ?.imagesList
                            ?.any { it.objectId == localObjectId }
                            ?: false
                    val imageFile = ChaoxingFaceHelper.getFaceImageFile(context, localObjectId)
                    existsInDataStore && imageFile.isFile && imageFile.length() > 0L
                }
                if (isFaceImagesUpToDate) {
                    if (!isDeviceInformationUpdated)
                        throw AlreadyExistedOtherUserException(
                            "${sharedEntity.userName}(${sharedEntity.phoneNumber}) 用户已经存在！"
                        )
                    return@withContext Triple(
                        ChaoxingImportOtherUserResultStatus.EXISTED_BUT_UPDATE_DEVICE_INFORMATION,
                        existedSession.name,
                        existedSession,
                    )
                }
                val faceClient =
                    ChaoxingHttpRequesterPool.getRequester(context, existedSession.phoneNumber)
                saveFaceImages(faceClient.okHttpClient, existedSession.phoneNumber)
                return@withContext Triple(
                    ChaoxingImportOtherUserResultStatus.EXISTED_BUT_UPDATE_FACE_IMAGES,
                    existedSession.name,
                    existedSession,
                )
            }

            val sessionUniqueId = sharedEntity.uniqueId?.takeIf { it.isNotEmpty() }
                ?: existedSession?.uniqueId?.takeIf { it.isNotEmpty() }
                ?: ChaoxingDeviceInfoHelper.randomUniqueId()
            val isHasSharedEnhancedInfo =
                sharedEntity.uniqueId?.isNotEmpty() == true &&
                        sharedEntity.deviceModel?.isNotBlank() == true
            val sessionDeviceModel = sharedEntity.deviceModel?.trim()
                ?.takeIf { ChaoxingDeviceInfoHelper.isValidDeviceModel(it) }
                ?: if (isHasSharedEnhancedInfo) {
                    ChaoxingDeviceInfoHelper.fallbackDeviceModel(
                        sharedEntity.phoneNumber,
                        sessionUniqueId
                    )
                } else {
                    existedSession?.deviceModel?.trim()
                        ?.takeIf { ChaoxingDeviceInfoHelper.isValidDeviceModel(it) }
                        ?: ChaoxingDeviceInfoHelper.randomDeviceModel()
                }
            val isEnhancedDeviceInformation = existedSession?.isEnhancedDeviceInformation == true ||
                    isHasSharedEnhancedInfo
            val virtualDeviceProfile = ChaoxingDeviceInfoHelper.createVirtualDeviceProfile(
                sharedEntity.phoneNumber,
                sessionUniqueId,
                sessionDeviceModel
            )
            val sessionUserAgent = ChaoxingClientConfig.current.resolveUserAgent(
                sessionUniqueId,
                sessionDeviceModel,
                virtualDeviceProfile
            )
            val sessionWebViewUserAgent = ChaoxingClientConfig.current.resolveWebViewUserAgent(
                sessionUniqueId,
                sessionDeviceModel,
                virtualDeviceProfile
            )
            val ownerLabel =
                "temp_save(${SignRouteDebugLogger.maskPhoneNumber(sharedEntity.phoneNumber)})"
            UaHeaderDebugLogger.logProfileLoaded(
                ownerLabel = ownerLabel,
                source = "saveOtherUser",
                uniqueId = sessionUniqueId,
                deviceModel = sessionDeviceModel,
                virtualDeviceProfile = virtualDeviceProfile,
                nativeUa = sessionUserAgent,
                webViewUa = sessionWebViewUserAgent
            )
            val tempOkHttpClient = ChaoxingHttpRequester.createIsolatedOkHttpClient(
                ownerLabel = ownerLabel,
                maxIdleConnections = 1,
                keepAliveDurationSeconds = 15L,
                isAddSignRoute = false,
                isForceOverrideUserAgent = true,
                webViewUserAgentProvider = { sessionWebViewUserAgent }
            ) { sessionUserAgent }

            val saveResult = runCatching {
                ChaoxingHttpClient.login(
                    tempOkHttpClient,
                    sharedEntity.phoneNumber,
                    sharedEntity.encryptedPassword,
                    context,
                    isSaveToDataStore = false,
                    isEncryptedPassword = true
                )
                val (userEntity, puid) =
                    ChaoxingHttpClient.getInfoWithIdentity(
                        tempOkHttpClient,
                        context,
                        sharedEntity.phoneNumber,
                        virtualDeviceProfile = virtualDeviceProfile,
                        isOtherUserAccount = true,
                    )

                val latestOccupiedDeviceCodes = ChaoxingDeviceInfoHelper.collectOccupiedDeviceCodes(
                    context.chaoxingDataStore.data.first(),
                    excludePhoneNumber = sharedEntity.phoneNumber
                )
                val sharedDeviceCode =
                    ChaoxingDeviceInfoHelper.normalizeSharedDeviceCode(sharedEntity.deviceCode)
                val isSharedDeviceCodeUsable = sharedDeviceCode != null &&
                        ChaoxingDeviceInfoHelper.isUsableDeviceCode(
                            sharedDeviceCode,
                            latestOccupiedDeviceCodes
                        )
                val isExistedDeviceCodeUsable = existedSession != null &&
                        ChaoxingDeviceInfoHelper.isUsableDeviceCode(
                            existedSession.deviceCode,
                            latestOccupiedDeviceCodes
                        )
                val (resolvedDeviceCode, isNotRandomizedDeviceCode, isDeviceCodeDuplicatedSignBefore) = when {
                    isSharedDeviceCodeUsable -> Triple(sharedDeviceCode, true, false)
                    isExistedDeviceCodeUsable -> Triple(
                        existedSession.deviceCode,
                        existedSession.isNotRandomizedDeviceCode,
                        existedSession.isDeviceCodeDuplicatedSignBefore
                    )

                    else -> Triple(
                        ChaoxingDeviceInfoHelper.generateUniqueIdBasedDeviceCode(
                            sessionUniqueId,
                            latestOccupiedDeviceCodes
                        ),
                        false,
                        false
                    )
                }

                val session = (existedSession?.toBuilder() ?: ChaoxingOtherUserSession.newBuilder())
                    .setPassword(sharedEntity.encryptedPassword.replace(" ", "+"))
                    .setName(sharedEntity.userName.ifEmpty { userEntity.name })
                    .setPuid(puid)
                    .setPhoneNumber(sharedEntity.phoneNumber)
                    .setUniqueId(sessionUniqueId)
                    .setDeviceModel(sessionDeviceModel)
                    .setDeviceCode(resolvedDeviceCode)
                    .setIsNotRandomizedDeviceCode(isNotRandomizedDeviceCode)
                    .setIsDeviceCodeDuplicatedSignBefore(isDeviceCodeDuplicatedSignBefore)
                    .setIsEnhancedDeviceInformation(isEnhancedDeviceInformation)
                    .setIsObsoleteSession(false)
                    .clearCookies()
                    .addAllCookies(
                        tempOkHttpClient.cookieJar.loadForRequest(
                            HttpUrl.Builder()
                                .scheme("https")
                                .host("chaoxing.com").build()
                        ).map { cookie ->
                            HttpCookie.newBuilder()
                                .setValue(cookie.value)
                                .setName(cookie.name)
                                .setHost(cookie.domain).build()
                        })
                    .build()

                if (existedSession == null) {
                    context.chaoxingDataStore.updateData { datastore ->
                        datastore.toBuilder().addOtherUsers(session).build()
                    }
                    saveFaceImages(tempOkHttpClient, sharedEntity.phoneNumber)
                    Triple(
                        ChaoxingImportOtherUserResultStatus.SUCCESS,
                        session.name,
                        session,
                    )
                } else {
                    context.chaoxingDataStore.updateData { datastore ->
                        val index =
                            datastore.otherUsersList.indexOfFirst { it.phoneNumber == session.phoneNumber }
                        if (index == -1) return@updateData datastore
                        datastore.toBuilder().removeOtherUsers(index).addOtherUsers(index, session)
                            .build()
                    }
                    ChaoxingHttpRequesterPool.invalidate(session.phoneNumber)
                    saveFaceImages(tempOkHttpClient, sharedEntity.phoneNumber)
                    Triple(
                        ChaoxingImportOtherUserResultStatus.EXISTED_BUT_UPDATE_PASSWORD,
                        session.name,
                        session,
                    )
                }
            }
            ChaoxingHttpRequester.evictOkHttpClient(tempOkHttpClient, ownerLabel, "temp_save_done")
            return@withContext saveResult.getOrThrow()
        }

    suspend fun markSessionObsoleted(session: ChaoxingOtherUserSession, context: Context) =
        withContext(Dispatchers.IO) {
            context.chaoxingDataStore.updateData { datastore ->
                val updatedSessions = datastore.otherUsersList.map {
                    if (it.phoneNumber == session.phoneNumber) it.toBuilder()
                        .setIsObsoleteSession(true).build() else it
                }
                datastore.toBuilder().clearOtherUsers().addAllOtherUsers(updatedSessions).build()
            }
        }

    suspend fun resetDeviceCodeOnDuplicatedSign(
        context: Context,
        phoneNumber: String
    ): String = withContext(Dispatchers.IO) {
        val currentDataStore = context.chaoxingDataStore.data.first()
        val excludedDeviceCodes = ChaoxingDeviceInfoHelper.collectOccupiedDeviceCodes(
            currentDataStore,
            excludePhoneNumber = null
        )
        val deviceCode = ChaoxingDeviceInfoHelper.generateUniqueDeviceCode(excludedDeviceCodes)
        val isLoginSession = currentDataStore.loginSession.phoneNumber == phoneNumber
        context.chaoxingDataStore.updateData { datastore ->
            datastore.toBuilder().apply {
                if (isLoginSession) {
                    setLoginSession(
                        loginSession.toBuilder()
                            .setDeviceCode(deviceCode)
                            .setIsNotRandomizedDeviceCode(false)
                            .setIsDeviceCodeDuplicatedSignBefore(true)
                            .build()
                    )
                } else {
                    otherUsersList.indexOfFirst { it.phoneNumber == phoneNumber }
                        .takeIf { it >= 0 }?.let { index ->
                            setOtherUsers(
                                index,
                                getOtherUsers(index).toBuilder()
                                    .setDeviceCode(deviceCode)
                                    .setIsNotRandomizedDeviceCode(false)
                                    .setIsDeviceCodeDuplicatedSignBefore(true)
                                    .build()
                            )
                        }
                }
            }.build()
        }
        if (isLoginSession) {
            ChaoxingDeviceInfoHelper.invalidateLocalDeviceCodeResolution()
        } else {
            ChaoxingHttpRequesterPool.invalidate(phoneNumber)
        }
        deviceCode
    }

    suspend fun ChaoxingOtherUserSession.getSessionPuid(context: Context): Int? {
        return if (this.hasPuid()) this.puid else this.cookiesList.firstOrNull { it.name == "_uid" }?.value?.toIntOrNull()
            ?.also {
                context.chaoxingDataStore.updateData { datastore ->
                    val index =
                        datastore.otherUsersList.indexOfFirst { it.phoneNumber == this@getSessionPuid.phoneNumber }
                    if (index != -1) {
                        datastore.toBuilder().removeOtherUsers(index).addOtherUsers(
                            index,
                            this@getSessionPuid.toBuilder().setPuid(it).build()
                        ).build()
                    } else {
                        datastore
                    }
                }
            }
    }
}
