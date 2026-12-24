/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingAccountHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingFaceHelper
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingOtherUserHelper.getSessionPuid
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignResult
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignStatus
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.DeviceBadge
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.OtherUserSessionRepairDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.selector.OtherUserInspectedFaceImageDialog
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.selector.OtherUserSelectionList
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.selector.OtherUserTagFilterBar
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.selector.SelectionRow
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser.selector.tagFilters
import org.aquamarine5.brainspark.chaoxingsignfaker.feature.sign.SignResultCard
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.LocalAppPreferences
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.FaceRecognitionData
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.FaceRecognitionImageStatus
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalImageLoader
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.OnlyAppDevelopedMode
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.displaySnackbar
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport

/** 选择项变更事件：区分初始化重置与按目标下标原地更新。 */
sealed interface UserSelectionChange {
    data class Reset(val values: List<Boolean>) : UserSelectionChange
    data class Set(val index: Int, val isSelected: Boolean) : UserSelectionChange
    data class SetMany(val indices: Collection<Int>, val isSelected: Boolean) : UserSelectionChange
}

@Composable
fun OtherUserSelectorComponent(
    navToOtherUser: () -> Unit,
    signStatuses: List<ChaoxingSignStatus>,
    onInitializeSignStatuses: (otherUserCount: Int, isCurrentAlreadySigned: Boolean) -> Unit,
    onMarkRetrying: (statusIndex: Int) -> Unit,
    onClearObsoleteSession: (statusIndex: Int) -> Unit,
    isCloneSession: Boolean,
    isCurrentAlreadySigned: Boolean,
    isSigning: MutableState<Boolean>,
    userSelections: List<Boolean>,
    onSelectionsChange: (UserSelectionChange) -> Unit,
    onRetrySignAction: suspend (index: Int, session: ChaoxingOtherUserSession, bypassChecking: Boolean) -> Result<ChaoxingSignResult>,
    hasSignRealtimeParameter: Boolean = false,
    userContent: @Composable ((index: Int) -> Unit)? = null,
    prefixTipsContent: @Composable (() -> Unit),
    suffixContent: @Composable (() -> Unit)? = null,
    faceRecognitionData: FaceRecognitionData? = null,
    onSignAction: (isSelf: Boolean, otherUserSessionList: List<ChaoxingOtherUserSession?>, indexList: List<Int>) -> Unit
) {
    LocalContext.current.let { context ->
        val signUserList = remember { mutableStateListOf<ChaoxingOtherUserSession>() }
        val hapticFeedback = LocalHapticFeedback.current
        val snackbarHost = LocalSnackbarHostState.current
        val coroutineScope = rememberCoroutineScope()
        val isDevelopedMode = LocalAppPreferences.current.isDevelopedMode
        var tagEntities by remember { mutableStateOf(emptyList<OtherUserTagType>()) }
        var selectedEmptyTags by remember { mutableStateOf(emptySet<Int>()) }
        var selfPhoneNumber by remember { mutableStateOf<String?>(null) }
        var isIgnoreAllConsistentDeviceCodeComponents by remember { mutableStateOf(false) }
        var ignoreExceptionUserIndex by remember {
            mutableStateOf<Pair<Int, ChaoxingOtherUserSession>?>(
                null
            )
        }
        var repairSessionIndex by remember { mutableStateOf<Int?>(null) }
        var repairedSessionForRetry by remember {
            mutableStateOf<Pair<Int, ChaoxingOtherUserSession>?>(
                null
            )
        }

        @OnlyAppDevelopedMode
        var inspectingFaceImagePhoneNumber by remember { mutableStateOf<String?>(null) }
        var inspectedFailedFaceImagePhoneNumber by remember { mutableStateOf<String?>(null) }

        @OnlyAppDevelopedMode
        var inspectedFaceImage by remember { mutableStateOf<Any?>(null) }

        val imageLoader = LocalImageLoader.current
        val allSelected = userSelections.drop(1).all { it } &&
            (isCurrentAlreadySigned || userSelections.firstOrNull() == true)
        repairSessionIndex?.let { sessionIndex ->
            val session = signUserList.getOrNull(sessionIndex)
            if (session != null) {
                OtherUserSessionRepairDialog(
                    sessionIndex = sessionIndex,
                    session = session,
                    pendingRetrySession = repairedSessionForRetry
                        ?.takeIf { it.first == sessionIndex }
                        ?.second,
                    onDismissRequest = {
                        repairSessionIndex = null
                        repairedSessionForRetry = null
                    },
                    onRepairSuccess = { repairedIndex, repairedSession ->
                        signUserList[repairedIndex] = repairedSession
                        onClearObsoleteSession(repairedIndex + 1)
                        if (hasSignRealtimeParameter) {
                            repairedSessionForRetry = repairedIndex to repairedSession
                        } else {
                            repairSessionIndex = null
                            onMarkRetrying(repairedIndex + 1)
                            coroutineScope.launch {
                                onRetrySignAction(repairedIndex, repairedSession, false)
                            }
                        }
                    },
                    onRetryRequest = { retryIndex, retrySession ->
                        onMarkRetrying(retryIndex + 1)
                        coroutineScope.launch {
                            onRetrySignAction(retryIndex, retrySession, false)
                        }
                    }
                )
            }
        }

        if (ignoreExceptionUserIndex != null) {
            SnackbarAlertDialog(onDismissRequest = {
                ignoreExceptionUserIndex = null
            }, icon = {
                Icon(
                    painterResource(R.drawable.ic_refresh_rounded),
                    null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                )
            }, text = {
                Text(buildAnnotatedString {
                    append("StarSign 在签到前的检测中判断此用户不在签到班级或已签到过，因此拒绝了此次签到操作，")
                    withStyle(SpanStyle(color = Color.Red)) {
                        append("此时直接重试签到依然会被同样的检测拒绝")
                    }
                    append("。\n如果你认为 StarSign 的判断存在问题，请点击【强制重试签到】按钮，StarSign 会忽略所有应用内的判断条件，直接进行签到，")
                    withStyle(SpanStyle(color = Color.Red)) {
                        append("但这会导致老师的已签名单中出现不在这个班级的学生，或产生重复的签到记录")
                    }
                    append("。")
                })
            }, confirmButton = {
                OutlinedButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    ignoreExceptionUserIndex = null
                }) {
                    Text("关闭")
                }
            }, dismissButton = {
                var isIgnoreExceptionSigning by remember { mutableStateOf(false) }
                Button(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    coroutineScope.launch {
                        isIgnoreExceptionSigning = true
                        val data = ignoreExceptionUserIndex!!
                        ignoreExceptionUserIndex = null
                        onMarkRetrying(data.first + 1)
                        onRetrySignAction(
                            data.first,
                            data.second,
                            true
                        )
                        isIgnoreExceptionSigning = false
                    }
                }, enabled = isIgnoreExceptionSigning.not()) {
                    Text("强制重试签到")
                }
            })
        }

        @OnlyAppDevelopedMode if (isDevelopedMode && faceRecognitionData != null && inspectingFaceImagePhoneNumber != null) {
            val phoneNumber = inspectingFaceImagePhoneNumber!!
            SnackbarAlertDialog(onDismissRequest = {
                inspectingFaceImagePhoneNumber = null
            }, title = {
                Text("用户 $phoneNumber 的人脸识别照片")
            }, text = { localSnackbarHost ->
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        ChaoxingFaceHelper.storedFaceRecognitionImages.peekValue()
                            ?.get(phoneNumber).orEmpty()
                            .map { ChaoxingFaceHelper.getFaceImageFile(context, it.objectId) }
                    ) { image ->
                        AsyncImage(
                            model = image,
                            imageLoader = imageLoader,
                            contentDescription = "人脸识别照片",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(110.dp)
                                .aspectRatio(3f / 4f)
                                .clip(RoundedCornerShape(5.dp))
                                .clickable {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    inspectedFaceImage = image
                                },
                            onError = {
                                it.result.throwable.snackbarReport(
                                    localSnackbarHost,
                                    coroutineScope,
                                    "人脸识别照片加载失败",
                                    hapticFeedback
                                )
                            }
                        )
                    }
                }
            }, confirmButton = {
                Button(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    inspectingFaceImagePhoneNumber = null
                }) { Text("关闭") }
            })
        }

        inspectedFaceImage?.let { image ->
            OtherUserInspectedFaceImageDialog(
                image = image,
                imageLoader = imageLoader,
                onDismissRequest = { inspectedFaceImage = null }
            )
        }

        if (faceRecognitionData != null) {
            inspectedFailedFaceImagePhoneNumber?.let { phoneNumber ->
                val info = faceRecognitionData.failedImageInfos[phoneNumber]
                val objectId = info?.first
                SnackbarAlertDialog(onDismissRequest = {
                    inspectedFailedFaceImagePhoneNumber = null
                }, title = {
                    Text("本次签到的人脸照片")
                }, text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AsyncImage(
                            model = info?.second
                                ?: objectId?.let {
                                    ChaoxingFaceHelper.getFaceImageFile(
                                        context,
                                        it
                                    )
                                },
                            imageLoader = imageLoader,
                            contentDescription = "本次签到人脸照片",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(3f / 4f)
                        )
                        Text("图片ID: ${objectId ?: "无"}")
                        val record = objectId?.let { id ->
                            ChaoxingFaceHelper.storedFaceRecognitionImages.peekValue()
                                ?.get(phoneNumber)?.firstOrNull { it.objectId == id }
                        }
                        Text("此前是否人脸识别失败过: ${if (record?.isFailureBefore == true) "是" else "否"}")
                        Text("使用次数: ${record?.useCount ?: 0}")
                    }
                }, confirmButton = {
                    Button(onClick = {
                        inspectedFailedFaceImagePhoneNumber = null
                    }) { Text("关闭") }
                })
            }
        }

        var isDatastoreLoadReady by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            val datastore = withContext(Dispatchers.IO) {
                context.chaoxingDataStore.data.first()
            }
            tagEntities = datastore.tagsLibraryList
            selfPhoneNumber = datastore.loginSession.phoneNumber
            isIgnoreAllConsistentDeviceCodeComponents =
                datastore.preferences.isIgnoreAllConsistentDeviceCodeComponents
            val data = datastore.otherUsersList.filter {
                it.phoneNumber != datastore.loginSession.phoneNumber
            }
            if (faceRecognitionData?.imageIconList?.value?.isEmpty() == true) {
                faceRecognitionData.imageIconList.value = buildList {
                    add(
                        if (datastore.faceRecognitionConfiguresMap[datastore.loginSession.phoneNumber]?.imagesList?.isNotEmpty() == true)
                            mutableStateOf(FaceRecognitionImageStatus.HaveImage)
                        else mutableStateOf(FaceRecognitionImageStatus.NoImage)
                    )
                    data.forEach {
                        add(
                            if (datastore.faceRecognitionConfiguresMap[it.phoneNumber]?.imagesList?.isNotEmpty() == true)
                                mutableStateOf(FaceRecognitionImageStatus.HaveImage)
                            else mutableStateOf(FaceRecognitionImageStatus.NoImage)
                        )
                    }
                }
            }
            val sortedSessions = if (isCloneSession) {
                val clonePhoneNumber = ChaoxingHttpClient.cloneInstance?.phoneNumber
                if (clonePhoneNumber != null) {
                    data.sortedBy { it.phoneNumber != clonePhoneNumber }
                } else {
                    data
                }
            } else {
                data
            }
            signUserList.clear()
            signUserList.addAll(sortedSessions)
            onInitializeSignStatuses(sortedSessions.size, isCurrentAlreadySigned)
            isDatastoreLoadReady = true
            onSelectionsChange(
                UserSelectionChange.Reset(
                    List(signUserList.size + 1) { it == 0 && !isCurrentAlreadySigned }
                )
            )
        }
        val scrollState = rememberScrollState()
        val scrollViewportCoordinates = remember { mutableStateOf<LayoutCoordinates?>(null) }
        val userRowCoordinates = remember { mutableMapOf<Int, LayoutCoordinates>() }
        val density = LocalDensity.current
        val gapPx = remember { with(density) { 80.dp.toPx() } }
        val showFab by remember {
            derivedStateOf {
                scrollState.maxValue > 0 && scrollState.value < scrollState.maxValue - gapPx
            }
        }

        fun performSign() {
            if (!userSelections.any { it }) {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                snackbarHost.displaySnackbar("请选择要签到的用户", coroutineScope)
                return
            }
            if (signStatuses.all { it.isSuccess == true }) {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                snackbarHost.displaySnackbar("所有用户均已签到", coroutineScope)
                return
            }
            val indexList = mutableListOf<Int>()
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            val isSelf = userSelections[0] && signStatuses.getOrNull(0)?.isSuccess != true
            if (isSelf)
                indexList.add(0)
            val otherUserSessionList =
                signUserList.mapIndexed { index, chaoxingOtherUserSession ->
                    if (userSelections[index + 1] && signStatuses.getOrNull(1 + index)?.isSuccess != true) {
                        indexList.add(index + 1)
                        chaoxingOtherUserSession
                    } else {
                        null
                    }
                }
            onSignAction(
                isSelf, otherUserSessionList, indexList
            )
            val targetCoordinates = indexList.firstOrNull()?.let(userRowCoordinates::get)
            val viewportCoordinates = scrollViewportCoordinates.value
            if (targetCoordinates != null && viewportCoordinates != null) {
                coroutineScope.launch {
                    val targetScrollPosition = (
                            scrollState.value + targetCoordinates.positionInRoot().y -
                                    viewportCoordinates.positionInRoot().y
                            ).roundToInt().coerceIn(0, scrollState.maxValue)
                    val scrollDistance = abs(targetScrollPosition - scrollState.value)
                    scrollState.animateScrollTo(
                        targetScrollPosition,
                        tween((300 + scrollDistance / 4).coerceIn(350, 900))
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(0f)
        ) {
            Column(
                modifier = Modifier
                    .padding(8.dp, 0.dp)
                    .verticalScroll(scrollState)
                    .onGloballyPositioned { scrollViewportCoordinates.value = it }
            ) {
                prefixTipsContent()

                AnimatedVisibility(
                    isDatastoreLoadReady && signUserList.size < 2,
                    enter = slideInVertically(tween(300), initialOffsetY = { -it }) + fadeIn(
                        tween(
                            300
                        )
                    ),
                    exit = slideOutVertically(tween(300), targetOffsetY = { it }) + fadeOut(
                        tween(
                            300
                        )
                    )
                ) {
                    Card(
                        onClick = {
                            hapticFeedback.performHapticFeedback(
                                HapticFeedbackType.ContextClick
                            )
                            navToOtherUser()
                        },
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF10AEC2)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(0.dp, 6.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(10.dp, 12.dp)
                                .fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Spacer(modifier = Modifier.width(10.5.dp))
                            Icon(
                                painterResource(R.drawable.ic_lightbulb),
                                contentDescription = "Help",
                                tint = Color.White,
                                modifier = Modifier.size(40.dp)
                            )
                            Spacer(modifier = Modifier.width(10.5.dp))
                            Text(
                                "如果你想给其他用户签到但还没有添加其他用户，可以点击此跳转至添加用户向导。",
                                color = Color.White,
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.W500,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                        }
                    }
                }

                suffixContent?.invoke()
                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    "选择要签到的用户：",
                    fontWeight = FontWeight.Bold
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(0.dp, 1.dp, 8.dp, 11.dp)
                ) {
                    if (isDatastoreLoadReady) {
                        val filters = remember(tagEntities, signUserList.toList()) {
                            tagFilters(tagEntities, signUserList.map { it.tagsList })
                        }
                        OtherUserTagFilterBar(
                            filters = filters,
                            selections = userSelections,
                            selectedEmptyTags = selectedEmptyTags,
                            isAllSelected = allSelected,
                            isEnabled = !isSigning.value,
                            onSelectAll = {
                                if (isSigning.value) return@OtherUserTagFilterBar
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                val startIndex = if (isCurrentAlreadySigned) 1 else 0
                                val targetIndices = (startIndex until userSelections.size).toList()
                                onSelectionsChange(UserSelectionChange.SetMany(targetIndices, !allSelected))
                            },
                            onToggleTag = { filter, isSelected ->
                                if (isSigning.value) return@OtherUserTagFilterBar
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                val indices = filter.members
                                if (indices.isEmpty()) {
                                    val id = filter.tag.id
                                    selectedEmptyTags = if (isSelected) selectedEmptyTags + id else selectedEmptyTags - id
                                } else {
                                    onSelectionsChange(UserSelectionChange.SetMany(indices, isSelected))
                                }
                            },
                            onAddTags = navToOtherUser
                        )
                    }
                    val self = ChaoxingHttpClient.instance!!
                    val rows = userSelections.take(signUserList.size + 1).mapIndexed { i, selected ->
                        val session = signUserList.getOrNull(i - 1)
                        val status = signStatuses.getOrNull(i) ?: ChaoxingSignStatus()
                        val phone = session?.phoneNumber ?: self.phoneNumber
                        SelectionRow(
                            id = session?.phoneNumber,
                            title = session?.name ?: "给自己签到",
                            subtitle = session?.phoneNumber ?: "${self.name} ($selfPhoneNumber)",
                            isSelected = selected,
                            isSuccessful = status.isSuccess == true,
                            isObsolete = session != null && (session.isObsoleteSession || status.isObsoleteSession),
                            isClone = session != null && isCloneSession && ChaoxingHttpClient.cloneInstance?.phoneNumber == phone,
                            faceIcon = faceRecognitionData?.imageIconList?.value?.getOrNull(i)?.value,
                            hasFailedImage = faceRecognitionData?.failedPhoneNumbers?.contains(phone) == true,
                            deviceBadge = if (session == null || isIgnoreAllConsistentDeviceCodeComponents) {
                                null
                            } else DeviceBadge.forDisplay(
                                session.isDeviceCodeDuplicatedSignBefore,
                                session.isNotRandomizedDeviceCode,
                                session.isEnhancedDeviceInformation
                            ),
                            isCaptchaResolvedByModel = status.isCaptchaResolvedByModel
                        )
                    }
                    OtherUserSelectionList(
                        rows = rows,
                        isEnabled = !isSigning.value,
                        onCheckedChange = { i, checked ->
                            if (isSigning.value) return@OtherUserSelectionList
                            onSelectionsChange(UserSelectionChange.Set(i, checked))
                        },
                        onPositioned = { i, coordinates -> userRowCoordinates[i] = coordinates },
                        onInspect = { inspectingFaceImagePhoneNumber = rows[it].id ?: self.phoneNumber },
                        onInspectFailed = { inspectedFailedFaceImagePhoneNumber = rows[it].id ?: self.phoneNumber },
                        onRepair = { repairSessionIndex = it - 1 },
                        avatarModel = { i ->
                            if (i == 0) {
                                var selfAvatarModel by remember {
                                    mutableStateOf<Any?>(
                                        null
                                    )
                                }
                                LaunchedEffect(ChaoxingHttpClient.instance!!.puid) {
                                    selfAvatarModel = ChaoxingAccountHelper.getCachedAvatar(
                                        context,
                                        ChaoxingHttpClient.instance!!.puid.toString(),
                                        ChaoxingHttpClient.instance!!.userEntity.pic
                                    )
                                }
                                selfAvatarModel
                            } else {
                                val session = signUserList[i - 1]
                                var otherUserAvatarModel by remember {
                                    mutableStateOf<Any?>(
                                        null
                                    )
                                }
                                LaunchedEffect(session) {
                                    session.getSessionPuid(context)?.let { puid ->
                                        otherUserAvatarModel =
                                            ChaoxingAccountHelper.getCachedAvatar(
                                                context,
                                                puid.toString(),
                                                ChaoxingAccountHelper.getAvatarUrl(puid)
                                            )
                                    }
                                }
                                otherUserAvatarModel
                            }
                        },
                        resultContent = { i ->
                            userContent?.invoke(i)
                            if (i == 0) {
                                SignResultCard(
                                    status = signStatuses.getOrNull(0) ?: ChaoxingSignStatus()
                                )
                            } else {
                                val index = i - 1
                                val session = signUserList[index]
                                val status = signStatuses.getOrNull(i) ?: ChaoxingSignStatus()
                                var isRetrying by remember { mutableStateOf(false) }
                                val isSessionObsolete =
                                    session.isObsoleteSession || status.isObsoleteSession
                                SignResultCard(
                                    status = status,
                                    onRetry = if (isSessionObsolete) null
                                    else ({
                                        if (status.isBypassCheckingRequired) {
                                            ignoreExceptionUserIndex = index to session
                                        } else if (isRetrying.not()) {
                                            isRetrying = true
                                            onMarkRetrying(i)
                                            coroutineScope.launch {
                                                try {
                                                    runCatching { onRetrySignAction(index, session, false) }
                                                        .onFailure { if (it is CancellationException) throw it }
                                                } finally {
                                                    isRetrying = false
                                                }
                                            }
                                        }
                                    })
                                )
                            }
                        }
                    )
                }

                val isSignActionEnabled = isSigning.value.not() && isDatastoreLoadReady
                Button(
                    onClick = { performSign() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = isSignActionEnabled
                ) {
                    Text("签到")
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
            val isFabSignEnabled = isSigning.value.not() && isDatastoreLoadReady
            AnimatedVisibility(
                visible = showFab,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            ) {
                FloatingActionButton(
                    onClick = {
                        if (isFabSignEnabled)
                            performSign()
                    },
                    containerColor = if (!isFabSignEnabled) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        FloatingActionButtonDefaults.containerColor
                    },
                    contentColor = if (!isFabSignEnabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    modifier = Modifier.alpha(if (!isFabSignEnabled) 0.6f else 1f)
                ) {
                    Icon(
                        painterResource(R.drawable.ic_clipboard_pen_line),
                        contentDescription = "签到",
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
        }
    }
}
