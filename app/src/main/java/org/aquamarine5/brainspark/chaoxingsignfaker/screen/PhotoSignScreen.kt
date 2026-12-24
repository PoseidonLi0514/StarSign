/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.screen

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CaptchaHandlerDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.components.CaptchaHandlerParams
import org.aquamarine5.brainspark.chaoxingsignfaker.components.cloneSessionGuard
import org.aquamarine5.brainspark.chaoxingsignfaker.components.httpClientGuard
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignActivityEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignOutEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.SignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignActivityPreloadResult
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignActivityStageScaffold
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.photo.MultiUserPhotoSignContent
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.photo.PhotoClickSignContent
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.photo.SingleSelfPhotoSignContent
import org.aquamarine5.brainspark.chaoxingsignfaker.navigation.toSignInput
import org.aquamarine5.brainspark.chaoxingsignfaker.signer.ChaoxingPhotoSigner

@Immutable
@Serializable
data class PhotoSignDestination(
    override val activeId: Long,
    override val classId: Int,
    override val courseId: Long,
    val extContent: String,
    val startTime: Long?,
    override val endTime: Long?,
    val isLate: Boolean,
    override val isCloneSession: Boolean,
    override val isOldSignVersion: Boolean = false,
    override val chatId: Long? = null
) : SignDestination {
    companion object {
        fun parseFromSignActivityEntity(
            activityEntity: ChaoxingSignActivityEntity,
            isLate: Boolean,
            isCloneSession: Boolean
        ): PhotoSignDestination {
            return PhotoSignDestination(
                activityEntity.id,
                activityEntity.course.classId,
                activityEntity.course.courseId,
                activityEntity.ext,
                activityEntity.startTime,
                activityEntity.endTime,
                isLate,
                isCloneSession
            )
        }
    }
}

private data class PhotoSignPreloadPayload(
    val isImageRequired: Boolean,
    val signOutEntity: ChaoxingSignOutEntity?
)

@Composable
fun PhotoSignScreen(
    destination: PhotoSignDestination,
    navBack: () -> Unit,
    navToOtherSign: (SignDestination) -> Unit,
    navToOtherUserDestination: () -> Unit
) {
    if (!cloneSessionGuard(destination.isCloneSession, onCloneInvalid = navBack)) return
    val client = httpClientGuard(onNavigateBack = navBack) ?: return
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current
    val signInput = remember(destination) { destination.toSignInput() }
    val signer = remember(client, signInput) { ChaoxingPhotoSigner(client, signInput) }
    var captchaValidateParams by remember {
        mutableStateOf<CaptchaHandlerParams<ChaoxingPhotoSigner>>(null)
    }
    captchaValidateParams?.let { (captchaSigner, onResult) ->
        CaptchaHandlerDialog(
            captchaSigner,
            onResult,
            onDismiss = { captchaValidateParams = null }
        )
    }

    SignActivityStageScaffold(
        startTime = destination.startTime,
        endTime = destination.endTime,
        isLate = destination.isLate,
        onNavigateBack = navBack,
        loadActivity = {
            val activeSigner = if (destination.isCloneSession) {
                ChaoxingPhotoSigner(ChaoxingHttpClient.cloneInstance!!, signInput)
            } else {
                signer
            }
            val status = activeSigner.preSign(context)
            val (isImageRequired, signOutEntity) = activeSigner.ifPhotoRequiredLogin()
            SignActivityPreloadResult(
                status = status,
                payload = PhotoSignPreloadPayload(
                    isImageRequired = isImageRequired,
                    signOutEntity = signOutEntity
                )
            )
        }
    ) { payload, isCurrentAlreadySigned ->
        Crossfade(payload.isImageRequired) { isImageRequired ->
            if (!isImageRequired) {
                PhotoClickSignContent(
                    destination = destination,
                    signInput = signInput,
                    signer = signer,
                    signOutEntity = payload.signOutEntity,
                    isCurrentAlreadySigned = isCurrentAlreadySigned,
                    onRequestCaptcha = { captchaValidateParams = it },
                    onNavigateToOtherSign = navToOtherSign,
                    onNavigateToOtherUser = navToOtherUserDestination
                )
            } else {
                var isSignForOther by remember { mutableStateOf<Boolean?>(null) }
                Crossfade(isSignForOther) { mode ->
                    when (mode) {
                        null -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(painterResource(R.drawable.ic_image_up), null)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text("这是一个图片签到")
                                Spacer(modifier = Modifier.height(6.dp))
                                Button(
                                    onClick = {
                                        hapticFeedback.performHapticFeedback(
                                            HapticFeedbackType.ContextClick
                                        )
                                        isSignForOther = false
                                    },
                                    enabled = !isCurrentAlreadySigned,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("为自己签到（从图库读取图片）")
                                }
                                Button(
                                    onClick = {
                                        hapticFeedback.performHapticFeedback(
                                            HapticFeedbackType.ContextClick
                                        )
                                        isSignForOther = true
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("为多人签到（拍摄或从图库读取多张图片）")
                                }
                            }
                        }

                        true -> {
                            MultiUserPhotoSignContent(
                                destination = destination,
                                signInput = signInput,
                                signer = signer,
                                signOutEntity = payload.signOutEntity,
                                isCurrentAlreadySigned = isCurrentAlreadySigned,
                                isActive = isSignForOther == true,
                                onRequestCaptcha = { captchaValidateParams = it },
                                onBackToModeSelector = { isSignForOther = null },
                                onNavigateToOtherSign = navToOtherSign,
                                onNavigateToOtherUser = navToOtherUserDestination
                            )
                        }

                        false -> {
                            SingleSelfPhotoSignContent(
                                destination = destination,
                                signer = signer,
                                signOutEntity = payload.signOutEntity,
                                isActive = isSignForOther == false,
                                onRequestCaptcha = { captchaValidateParams = it },
                                onBackToModeSelector = { isSignForOther = null },
                                onNavigateToOtherSign = navToOtherSign,
                                onNavigateBack = navBack
                            )
                        }
                    }
                }
            }
        }
    }
}
