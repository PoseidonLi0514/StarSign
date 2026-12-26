package io.starsign.app.feature.dorm

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.data.dorm.DormInviteDto
import io.starsign.app.data.dorm.DormInvitePreviewResponse
import io.starsign.app.data.dorm.DormMemberDto
import io.starsign.app.data.dorm.DormPendingJoinRequestDto
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.datastore.ChaoxingFaceRecognitionImage
import io.starsign.app.feature.otheruser.OtherUserPhotoSection
import kotlinx.coroutines.CancellationException

private const val MAX_PASTE_INVITE_LEN = 512

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CreateDormLobbyDialog(
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (dormName: String, maxMembers: Int, ttlMinutes: Int) -> Unit
) {
    var dormName by rememberSaveable { mutableStateOf("") }
    var maxMembers by rememberSaveable { mutableIntStateOf(DormRules.DEFAULT_MAX_MEMBERS) }
    var ttlMinutes by rememberSaveable { mutableIntStateOf(DormRules.DEFAULT_LOBBY_TTL_MINUTES) }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("面对面创建寝室") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = dormName,
                    onValueChange = { if (it.length <= 24) dormName = it },
                    label = { Text("寝室名称（如：5栋302）") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("人数上限（满员后自动锁定）", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    DormRules.MEMBER_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = maxMembers == preset,
                            onClick = { maxMembers = preset },
                            enabled = !isBusy,
                            label = { Text("${preset}人") }
                        )
                    }
                }
                Text("建寝码有效时长", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    DormRules.LOBBY_TTL_OPTIONS.forEach { ttl ->
                        FilterChip(
                            selected = ttlMinutes == ttl,
                            onClick = { ttlMinutes = ttl },
                            enabled = !isBusy,
                            label = { Text("${ttl}分钟") }
                        )
                    }
                }
                Text(
                    "系统将生成随机 6 位建寝码；在场室友输入同一建寝码进入大厅，由你核对名单后确认发车。",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(dormName.trim(), maxMembers, ttlMinutes) },
                enabled = !isBusy && dormName.isNotBlank()
            ) {
                Text("生成建寝码")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

@Composable
internal fun JoinLobbyByCodeDialog(
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var code by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("输入 6 位建寝码") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { input ->
                        // 仅接收 ASCII 数字，避免全角或非拉丁数字触发服务端格式校验失败
                        code = input.filter { it in '0'..'9' }.take(6)
                    },
                    label = { Text("6 位数字建寝码") },
                    singleLine = true,
                    enabled = !isBusy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "进入大厅后仅展示你的姓名与脱敏手机号，等待发起人核对全部室友并确认建寝后才会端到端同步账号。",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(code) },
                enabled = !isBusy && code.length == 6
            ) {
                Text("进入大厅")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

@Composable
internal fun PasteDormInviteDialog(
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSubmitParsedInvite: (DormRules.ParsedDormInvite) -> Unit
) {
    val context = LocalContext.current
    var rawText by rememberSaveable { mutableStateOf("") }
    var inlineError by rememberSaveable { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("粘贴寝室邀请链接") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { input ->
                        rawText = input.take(MAX_PASTE_INVITE_LEN)
                        inlineError = null
                    },
                    label = { Text("starsign://dorm-join?...") },
                    isError = inlineError != null,
                    supportingText = inlineError?.let { msg -> { Text(msg) } },
                    enabled = !isBusy,
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        val pastedResult = runCatching {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            val clip = cm?.primaryClip
                            clip?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)
                                ?.coerceToText(context)
                                ?.toString()
                                .orEmpty()
                                .take(MAX_PASTE_INVITE_LEN)
                        }
                        if (pastedResult.isFailure) {
                            inlineError = "无法读取剪贴板内容，请手动粘贴邀请链接"
                        } else {
                            val pasted = pastedResult.getOrDefault("")
                            if (pasted.isNotBlank()) {
                                rawText = pasted
                                inlineError = null
                            } else {
                                inlineError = "剪贴板为空，请先复制室友分享的邀请链接"
                            }
                        }
                    },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("从剪贴板粘贴")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsed = DormRules.parseInviteInput(rawText)
                    if (parsed == null) {
                        inlineError = "未识别到有效的 StarSign 寝室邀请链接，请检查是否完整复制"
                    } else {
                        inlineError = null
                        onSubmitParsedInvite(parsed)
                    }
                },
                enabled = !isBusy && rawText.isNotBlank()
            ) {
                Text("预览寝室成员")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

@Composable
internal fun PreviewDormInviteDialog(
    preview: DormInvitePreviewResponse,
    isBusy: Boolean,
    facePhotos: List<ChaoxingFaceRecognitionImage>,
    selectedFaceIds: Set<String>,
    isAttachFacePhotos: Boolean,
    faceImageModel: (String) -> Any?,
    onAttachFaceChange: (Boolean) -> Unit,
    onToggleFaceId: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirmApply: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = {
            Text(
                text = "确认申请加入「${preview.dormName}」",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "当前成员 ${preview.memberCount} / ${preview.maxMembers} 人（需至少 ${preview.requiredApprovals} 位现有室友同意方可入寝）：",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                preview.members.forEach { member ->
                    key(member.memberId) {
                        Text(
                            text = "• ${member.displayName}（${member.maskedPhone}）${if (member.role == DormRules.ROLE_OWNER) " [发起人]" else ""}",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    "安全提示：审批通过后，你的学习通主账号将端到端加密同步给寝室成员用于代签；请确认以上成员均为你的室友。",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.primary
                )
                OtherUserPhotoSection(
                    facePhotos = facePhotos,
                    selectedIds = selectedFaceIds,
                    attachFacePhotos = isAttachFacePhotos,
                    imageModel = faceImageModel,
                    onAttachChange = onAttachFaceChange,
                    onToggle = onToggleFaceId
                )
            }
        },
        confirmButton = {
            Button(onClick = onConfirmApply, enabled = !isBusy) {
                Text("确认提交申请")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CreateInviteOptionsDialog(
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    var ttlMinutes by rememberSaveable { mutableIntStateOf(DormRules.DEFAULT_INVITE_TTL_MINUTES) }
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("生成临时邀请二维码") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("选择邀请二维码有效时长：", fontSize = 13.sp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    DormRules.INVITE_TTL_OPTIONS.forEach { ttl ->
                        FilterChip(
                            selected = ttlMinutes == ttl,
                            onClick = { ttlMinutes = ttl },
                            enabled = !isBusy,
                            label = { Text("${ttl}分") }
                        )
                    }
                }
                Text(
                    "新室友扫码后仍须经过超过 50% 现有成员同意（且无人标记“不认识”）才能正式入寝并获得账号池密钥。",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(ttlMinutes) }, enabled = !isBusy) {
                Text("生成二维码")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

@Composable
internal fun ShowDormInviteQrDialog(
    invite: DormInviteDto,
    dormName: String,
    serverTimeAnchor: DormServerTimeAnchor?,
    isBusy: Boolean,
    onFeedback: (String) -> Unit,
    onRevoke: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var qrBitmap by remember(invite.inviteUrl) { mutableStateOf<Bitmap?>(null) }
    var isQrLoading by remember(invite.inviteUrl) { mutableStateOf(true) }
    var isQrFailed by remember(invite.inviteUrl) { mutableStateOf(false) }

    LaunchedEffect(invite.inviteUrl) {
        isQrLoading = true
        isQrFailed = false
        val result = runCatching { generateDormQrBitmap(invite.inviteUrl) }
        result.exceptionOrNull()?.let { throwable ->
            if (throwable is CancellationException) throw throwable
        }
        qrBitmap = result.getOrNull()
        isQrFailed = result.isFailure
        isQrLoading = false
    }

    val cachedImageBitmap = remember(qrBitmap) { qrBitmap?.asImageBitmap() }
    val shareText = "邀请你加入 StarSign 寝室「$dormName」，复制本链接并在“寝室”页粘贴或扫码申请（需过半室友同意）：${invite.inviteUrl}"

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("寝室补录邀请二维码") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DormCountdownScope(
                    expiresAtMs = invite.expiresAtMs,
                    serverTimeAnchor = serverTimeAnchor
                ) { countdown, isExpired ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .aspectRatio(1f)
                            .border(
                                BorderStroke(
                                    2.dp,
                                    if (isExpired) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary
                                ),
                                RoundedCornerShape(10.dp)
                            )
                            .padding(10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            isExpired -> Text(
                                text = "当前邀请二维码已过期\n请关闭后重新生成",
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.error
                            )

                            isQrLoading -> CircularProgressIndicator()

                            isQrFailed || cachedImageBitmap == null -> Text(
                                text = "二维码生成失败，请使用下方复制链接功能",
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.error
                            )

                            else -> Image(
                                bitmap = cachedImageBitmap,
                                contentDescription = "寝室邀请二维码",
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    Text(
                        text = if (isExpired) "该邀请已失效" else "剩余有效期：$countdown",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (isExpired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "可面对面扫码，或把邀请链接发到寝室群；申请提交后须超半数室友同意。",
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                if (cm == null) {
                                    onFeedback("无法访问系统剪贴板")
                                    return@OutlinedButton
                                }
                                runCatching {
                                    val clip = ClipData.newPlainText("StarSign 寝室邀请", shareText).apply {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            description.extras = PersistableBundle().apply {
                                                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                            }
                                        }
                                    }
                                    cm.setPrimaryClip(clip)
                                }.onSuccess {
                                    onFeedback("已复制邀请链接")
                                }.onFailure {
                                    onFeedback("复制邀请链接失败")
                                }
                            },
                            enabled = !isBusy && !isExpired,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("复制链接")
                        }
                        Button(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent.createChooser(
                                            Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareText)
                                            },
                                            "分享寝室邀请链接"
                                        )
                                    )
                                }.onFailure {
                                    onFeedback("未找到可用的分享应用，请改用复制链接")
                                }
                            },
                            enabled = !isBusy && !isExpired,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("发到群里")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("关闭") }
        },
        dismissButton = {
            TextButton(
                onClick = onRevoke,
                enabled = !isBusy,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) {
                Text("作废此二维码")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditMaxMembersDialog(
    currentCount: Int,
    currentMax: Int,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val presets = DormRules.MEMBER_PRESETS.filter { it >= currentCount }
    var selected by rememberSaveable(currentMax, currentCount) {
        mutableIntStateOf(if (currentMax in presets) currentMax else (presets.firstOrNull() ?: currentMax))
    }
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("调整寝室人数上限") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "当前已有 $currentCount 人，最高支持 ${DormRules.MAX_MAX_MEMBERS} 人（若调至与当前人数相等将自动锁定招新）：",
                    fontSize = 13.sp
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = selected == preset,
                            onClick = { selected = preset },
                            enabled = !isBusy,
                            label = { Text("${preset}人") }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selected) },
                enabled = !isBusy && selected >= currentCount
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

@Composable
internal fun ConfirmRejectJoinRequestDialog(
    request: DormPendingJoinRequestDto,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirmReject: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("确认拦截该入寝申请？") },
        text = {
            Text(
                "确认将「${request.displayName}（${request.maskedPhone}）」标记为不认识并立刻拦截吗？一票否决后该申请将立即终止，且对方无法使用当前邀请码重新申请。",
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirmReject,
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Text("确认拦截")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

@Composable
internal fun ConfirmCancelLobbyDialog(
    dormName: String,
    isOwner: Boolean,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text(if (isOwner) "确认取消本次建寝？" else "确认退出建寝大厅？") },
        text = {
            Text(
                if (isOwner) {
                    "取消后「$dormName」面对面建寝大厅将立即解散，已进入大厅的室友需要重新输入新建寝码。"
                } else {
                    "确定要退出「$dormName」面对面建寝大厅吗？"
                },
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isBusy,
                colors = if (isOwner) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) {
                Text(if (isOwner) "确认取消建寝" else "确认退出")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("再想想") }
        }
    )
}

@Composable
internal fun ConfirmKickProposalDialog(
    member: DormMemberDto,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var reason by rememberSaveable(member.memberId) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("发起移出投票") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "将发起移出「${member.displayName}（${member.maskedPhone}）」的投票，须超过 50% 其他室友同意才会执行，执行后会自动轮换寝室加密密钥。",
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { if (it.length <= 40) reason = it },
                    label = { Text("移出原因（选填，如：换寝室）") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(reason.trim()) },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Text("发起投票")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

@Composable
internal fun ConfirmLeaveDormDialog(
    dormName: String,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirmLeave: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("确认退出「$dormName」？") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("退出后将立即执行以下操作：", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text("1. 停止与该寝室的账号池同步，你的加密凭据会从服务端移除，其余室友下次同步时也会自动移除你的账号；", fontSize = 12.sp, lineHeight = 17.sp)
                Text("2. 你本机代签列表中归属该寝室的全部室友账号（含建寝前曾手动添加过的同寝室友）及寝室标签将一并清理；", fontSize = 12.sp, lineHeight = 17.sp)
                Text(
                    "3. 安全提示：若因换寝室或信任变更退出，建议修改一次学习通密码，使旧凭证在对方设备彻底失效。",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmLeave,
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Text("确认退出并清理")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

@Composable
internal fun PostLeaveSecurityTipDialog(
    removedCount: Int,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("已退出寝室") },
        text = {
            Text(
                "已从本机清理 $removedCount 个寝室同步账号，并通知服务端撤销你的寝室成员身份与加密密文。\n\n为了彻底防止旧凭据被离线留存，如有安全顾虑，建议前往学习通修改一次登录密码。",
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("我知道了") }
        }
    )
}
