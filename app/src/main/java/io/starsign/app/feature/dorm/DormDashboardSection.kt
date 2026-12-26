package io.starsign.app.feature.dorm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.R
import io.starsign.app.components.CommonCardTip
import io.starsign.app.data.dorm.DormInviteDto
import io.starsign.app.data.dorm.DormMemberDto
import io.starsign.app.data.dorm.DormMemberLocalSyncStatus
import io.starsign.app.data.dorm.DormPendingJoinRequestDto
import io.starsign.app.data.dorm.DormPendingKickProposalDto
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.data.dorm.DormSnapshotDto
import io.starsign.app.data.dorm.DormSyncReport
import io.starsign.app.datastore.ChaoxingFaceRecognitionImage
import io.starsign.app.feature.otheruser.OtherUserPhotoSection
import io.starsign.app.ui.theme.Orange

@Composable
internal fun DormDashboardSection(
    dorm: DormSnapshotDto,
    myMemberId: String,
    hasRoomKey: Boolean,
    needsKeyRotation: Boolean,
    serverTimeAnchor: DormServerTimeAnchor?,
    isBusy: Boolean,
    isLocalProfileDirty: Boolean,
    isAccountMismatch: Boolean,
    memberSyncStatuses: Map<String, DormMemberLocalSyncStatus>,
    syncReport: DormSyncReport?,
    facePhotos: List<ChaoxingFaceRecognitionImage>,
    selectedFaceIds: Set<String>,
    isAttachFacePhotos: Boolean,
    faceImageModel: (String) -> Any?,
    onAttachFaceChange: (Boolean) -> Unit,
    onToggleFaceId: (String) -> Unit,
    onRefreshSync: () -> Unit,
    onSyncMyUpdatedAccount: () -> Unit,
    onApproveJoinRequest: (DormPendingJoinRequestDto) -> Unit,
    onRequestRejectJoinRequest: (DormPendingJoinRequestDto) -> Unit,
    onVoteKickProposal: (DormPendingKickProposalDto, Boolean) -> Unit,
    onOpenCreateInvite: () -> Unit,
    onShowActiveInvite: (DormInviteDto) -> Unit,
    onRevokeInvite: () -> Unit,
    onToggleLock: (Boolean) -> Unit,
    onEditMaxMembers: () -> Unit,
    onProposeKick: (DormMemberDto) -> Unit,
    onLeaveDorm: () -> Unit
) {
    val isOwner = dorm.ownerMemberId == myMemberId
    val isFull = dorm.members.size >= dorm.maxMembers
    val pendingKickTargetIds = dorm.pendingKickProposals.mapTo(HashSet()) { it.targetMemberId }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DormOverviewCard(
            dorm = dorm,
            isBusy = isBusy,
            onRefreshSync = onRefreshSync
        )

        DormStatusAlertsSection(
            hasRoomKey = hasRoomKey,
            needsKeyRotation = needsKeyRotation,
            isAccountMismatch = isAccountMismatch,
            isLocalProfileDirty = isLocalProfileDirty,
            syncReport = syncReport,
            isBusy = isBusy,
            onRefreshSync = onRefreshSync,
            onSyncMyUpdatedAccount = onSyncMyUpdatedAccount
        )

        if (dorm.pendingJoinRequests.isNotEmpty()) {
            DormPendingJoinsCard(
                requests = dorm.pendingJoinRequests,
                isLocked = dorm.isLocked,
                hasRoomKey = hasRoomKey,
                needsKeyRotation = needsKeyRotation,
                isBusy = isBusy,
                onApprove = onApproveJoinRequest,
                onRequestReject = onRequestRejectJoinRequest
            )
        }

        if (dorm.pendingKickProposals.isNotEmpty()) {
            DormPendingKicksCard(
                proposals = dorm.pendingKickProposals,
                isBusy = isBusy,
                onVoteKickProposal = onVoteKickProposal
            )
        }

        DormInviteAndLockCard(
            dorm = dorm,
            isOwner = isOwner,
            isFull = isFull,
            serverTimeAnchor = serverTimeAnchor,
            isBusy = isBusy,
            onOpenCreateInvite = onOpenCreateInvite,
            onShowActiveInvite = onShowActiveInvite,
            onRevokeInvite = onRevokeInvite,
            onToggleLock = onToggleLock,
            onEditMaxMembers = onEditMaxMembers
        )

        DormMySyncConfigCard(
            isAccountMismatch = isAccountMismatch,
            hasRoomKey = hasRoomKey,
            isBusy = isBusy,
            facePhotos = facePhotos,
            selectedFaceIds = selectedFaceIds,
            isAttachFacePhotos = isAttachFacePhotos,
            faceImageModel = faceImageModel,
            onAttachFaceChange = onAttachFaceChange,
            onToggleFaceId = onToggleFaceId,
            onSyncMyUpdatedAccount = onSyncMyUpdatedAccount
        )

        DormMembersCard(
            dorm = dorm,
            myMemberId = myMemberId,
            hasRoomKey = hasRoomKey,
            memberSyncStatuses = memberSyncStatuses,
            pendingKickTargetIds = pendingKickTargetIds,
            isBusy = isBusy,
            onProposeKick = onProposeKick
        )

        if (dorm.events.isNotEmpty()) {
            DormEventsCard(events = dorm.events)
        }

        OutlinedButton(
            onClick = onLeaveDorm,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error
            )
        ) {
            Icon(painterResource(R.drawable.ic_log_out), null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("退出寝室并清理全部寝室同步账号")
        }
    }
}

@Composable
private fun DormOverviewCard(
    dorm: DormSnapshotDto,
    isBusy: Boolean,
    onRefreshSync: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = dorm.dormName,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${dorm.members.size} / ${dorm.maxMembers} 人 · 端到端加密 v${dorm.keyVersion} · ${if (dorm.isLocked) "已锁定" else "可招新"}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                }
                IconButton(onClick = onRefreshSync, enabled = !isBusy) {
                    Icon(
                        painterResource(R.drawable.ic_refresh_rounded),
                        contentDescription = "刷新并同步",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun DormStatusAlertsSection(
    hasRoomKey: Boolean,
    needsKeyRotation: Boolean,
    isAccountMismatch: Boolean,
    isLocalProfileDirty: Boolean,
    syncReport: DormSyncReport?,
    isBusy: Boolean,
    onRefreshSync: () -> Unit,
    onSyncMyUpdatedAccount: () -> Unit
) {
    if (!hasRoomKey) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "本机尚未获取到当前版本寝室密钥",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    text = "暂无法解密室友账号或审批新人入寝。请点击下方刷新重新拉取密钥信封；若此前卸载重装过应用，需退出后重新扫码加入。",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.88f)
                )
                OutlinedButton(
                    onClick = onRefreshSync,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("刷新并重新获取密钥")
                }
            }
        }
    } else if (needsKeyRotation) {
        CommonCardTip(
            icon = R.drawable.ic_triangle_alert,
            containerColor = Orange,
            contentColor = Color.Black,
            text = "检测到寝室成员发生变动，需完成端到端加密密钥轮换后才可继续审批新人；点击右上角刷新按钮即可自动完成轮换。"
        )
    }

    if (isAccountMismatch) {
        CommonCardTip(
            icon = R.drawable.ic_triangle_alert,
            containerColor = Orange,
            contentColor = Color.Black,
            text = "检测到本机当前登录的学习通账号与当初加入寝室的账号不一致，已自动暂停上传与人脸共享修改以防误覆盖；如需更换账号请先退出寝室再重新加入。"
        )
    }

    if (isLocalProfileDirty && !isAccountMismatch) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer
            )
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "检测到你的学习通账号信息已变更",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "密码、人脸共享选项或设备信息有变动。为保护隐私不会后台自动上传，请确认后点击下方按钮同步给室友。",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.88f)
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onSyncMyUpdatedAccount,
                    enabled = !isBusy && hasRoomKey,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("点击同步我的最新信息到寝室")
                }
            }
        }
    }

    val failedMembers = syncReport?.failedMembers.orEmpty()
    if (failedMembers.isNotEmpty()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer
            )
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "有 ${failedMembers.size} 位室友账号暂未同步成功",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Spacer(Modifier.height(4.dp))
                failedMembers.forEach { failure ->
                    key(failure.memberId) {
                        Text(
                            text = "• ${failure.displayName}：${failure.message}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "可提醒对应室友重新登录学习通后在寝室页点一次“手动同步我的最新密码 / 人脸”。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                )
            }
        }
    }
}

@Composable
private fun DormPendingJoinsCard(
    requests: List<DormPendingJoinRequestDto>,
    isLocked: Boolean,
    hasRoomKey: Boolean,
    needsKeyRotation: Boolean,
    isBusy: Boolean,
    onApprove: (DormPendingJoinRequestDto) -> Unit,
    onRequestReject: (DormPendingJoinRequestDto) -> Unit
) {
    val canApproveNow = !isLocked && hasRoomKey && !needsKeyRotation
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "待审核入寝申请（${requests.size}）",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            if (!canApproveNow) {
                Text(
                    text = when {
                        isLocked -> "当前寝室已锁定，请先解锁招新后再同意新人加入。"
                        !hasRoomKey -> "本机尚未获取到寝室密钥，请先刷新同步后再审批。"
                        else -> "寝室密钥正在等待轮换，请先刷新完成后再同意新人加入。"
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }
            requests.forEach { req ->
                key(req.requestId) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "${req.displayName}（${req.maskedPhone}）",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "已同意 ${req.approveCount} / ${req.requiredApprovals} 人" +
                                    if (req.approverNames.isNotEmpty()) "（${req.approverNames.joinToString("、")}）" else "",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { onApprove(req) },
                                    enabled = !isBusy && !req.hasMyVote && canApproveNow,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (req.hasMyVote) "我已同意" else "同意加入")
                                }
                                OutlinedButton(
                                    onClick = { onRequestReject(req) },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error
                                    )
                                ) {
                                    Text("不认识 / 拦截")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DormPendingKicksCard(
    proposals: List<DormPendingKickProposalDto>,
    isBusy: Boolean,
    onVoteKickProposal: (DormPendingKickProposalDto, Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "成员移出投票（${proposals.size}）",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            proposals.forEach { prop ->
                key(prop.proposalId) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "移出：${prop.targetDisplayName}（${prop.targetMaskedPhone}）",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "发起人：${prop.initiatorDisplayName}" +
                                    if (prop.reason.isNotBlank()) " · 原因：${prop.reason}" else "",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "赞成 ${prop.approveCount} / ${prop.requiredApprovals} 人，反对 ${prop.rejectCount} 人",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (prop.canVote) {
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { onVoteKickProposal(prop, true) },
                                        enabled = !isBusy && prop.myDecision != DormRules.DECISION_APPROVE,
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error
                                        )
                                    ) {
                                        Text(if (prop.myDecision == DormRules.DECISION_APPROVE) "已赞成移出" else "同意移出")
                                    }
                                    OutlinedButton(
                                        onClick = { onVoteKickProposal(prop, false) },
                                        enabled = !isBusy && prop.myDecision != DormRules.DECISION_REJECT,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(if (prop.myDecision == DormRules.DECISION_REJECT) "已反对" else "反对移出")
                                    }
                                }
                            } else {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "该移出投票针对本人，你无法参与表决。",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DormInviteAndLockCard(
    dorm: DormSnapshotDto,
    isOwner: Boolean,
    isFull: Boolean,
    serverTimeAnchor: DormServerTimeAnchor?,
    isBusy: Boolean,
    onOpenCreateInvite: () -> Unit,
    onShowActiveInvite: (DormInviteDto) -> Unit,
    onRevokeInvite: () -> Unit,
    onToggleLock: (Boolean) -> Unit,
    onEditMaxMembers: () -> Unit
) {
    val activeInvite = dorm.activeInvite
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("补录室友与安全门禁", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (activeInvite != null) {
                DormCountdownScope(
                    expiresAtMs = activeInvite.expiresAtMs,
                    serverTimeAnchor = serverTimeAnchor
                ) { countdown, isExpired ->
                    if (!isExpired) {
                        Text(
                            text = "当前有临时邀请码生效中，剩余 $countdown（由 ${activeInvite.createdByName.ifBlank { "室友" }} 创建）",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onShowActiveInvite(activeInvite) },
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("查看邀请二维码")
                            }
                            OutlinedButton(
                                onClick = onRevokeInvite,
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("立即关闭邀请")
                            }
                        }
                    } else {
                        CreateInvitePrimaryButton(
                            dorm = dorm,
                            isFull = isFull,
                            isBusy = isBusy,
                            onOpenCreateInvite = onOpenCreateInvite
                        )
                    }
                }
            } else {
                CreateInvitePrimaryButton(
                    dorm = dorm,
                    isFull = isFull,
                    isBusy = isBusy,
                    onOpenCreateInvite = onOpenCreateInvite
                )
            }
            if (isOwner) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onToggleLock(!dorm.isLocked) },
                        enabled = !isBusy && (!dorm.isLocked || !isFull),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (dorm.isLocked) "解锁招新" else "锁定寝室")
                    }
                    OutlinedButton(
                        onClick = onEditMaxMembers,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("人数上限（${dorm.maxMembers}）")
                    }
                }
                if (dorm.isLocked && isFull) {
                    Text(
                        text = "当前已达人数上限，如需解锁招新请先点击右侧调高人数上限。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateInvitePrimaryButton(
    dorm: DormSnapshotDto,
    isFull: Boolean,
    isBusy: Boolean,
    onOpenCreateInvite: () -> Unit
) {
    Button(
        onClick = onOpenCreateInvite,
        enabled = !isBusy && !dorm.isLocked && !isFull,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            when {
                isFull -> "寝室人数已满（${dorm.members.size}/${dorm.maxMembers}）"
                dorm.isLocked -> "寝室已锁定（请先由发起人解锁）"
                else -> "生成短时效补录二维码"
            }
        )
    }
}

@Composable
private fun DormMySyncConfigCard(
    isAccountMismatch: Boolean,
    hasRoomKey: Boolean,
    isBusy: Boolean,
    facePhotos: List<ChaoxingFaceRecognitionImage>,
    selectedFaceIds: Set<String>,
    isAttachFacePhotos: Boolean,
    faceImageModel: (String) -> Any?,
    onAttachFaceChange: (Boolean) -> Unit,
    onToggleFaceId: (String) -> Unit,
    onSyncMyUpdatedAccount: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Text(
                text = "我的同步配置（仅同步本人主账号）",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )
            if (isAccountMismatch) {
                Text(
                    text = "当前主账号与加入寝室时的账号不一致，已锁定人脸照片共享配置。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                )
            } else {
                OtherUserPhotoSection(
                    facePhotos = facePhotos,
                    selectedIds = selectedFaceIds,
                    attachFacePhotos = isAttachFacePhotos,
                    imageModel = faceImageModel,
                    onAttachChange = onAttachFaceChange,
                    onToggle = onToggleFaceId
                )
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = onSyncMyUpdatedAccount,
                enabled = !isBusy && !isAccountMismatch && hasRoomKey,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
            ) {
                Text("手动同步我的最新密码 / 人脸到寝室")
            }
        }
    }
}

@Composable
private fun DormMembersCard(
    dorm: DormSnapshotDto,
    myMemberId: String,
    hasRoomKey: Boolean,
    memberSyncStatuses: Map<String, DormMemberLocalSyncStatus>,
    pendingKickTargetIds: Set<String>,
    isBusy: Boolean,
    onProposeKick: (DormMemberDto) -> Unit
) {
    val canStartKickVote = dorm.members.size > 2
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "寝室成员（${dorm.members.size}）",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "同步后的室友账号已自动去重并归入“代签”页，签到选人时可直接按寝室标签一键勾选。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (dorm.members.size == 2) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "当前寝室仅剩 2 人，不支持发起投票移出；如需解除互助请直接点击页面底部的“退出寝室”。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            dorm.members.forEachIndexed { index, member ->
                key(member.memberId) {
                    if (index > 0) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        )
                    }
                    val status = memberSyncStatuses[member.memberId]
                        ?: when {
                            member.memberId == myMemberId -> DormMemberLocalSyncStatus.SELF
                            member.payload == null -> DormMemberLocalSyncStatus.WAITING_UPLOAD
                            !hasRoomKey -> DormMemberLocalSyncStatus.KEY_UNAVAILABLE
                            else -> DormMemberLocalSyncStatus.WAITING_UPLOAD
                        }
                    val statusLabel = when (status) {
                        DormMemberLocalSyncStatus.SELF -> "本机主账号"
                        DormMemberLocalSyncStatus.SYNCED -> if (member.payload?.hasFacePhotos == true) "已同步 · 含人脸" else "已同步"
                        DormMemberLocalSyncStatus.WAITING_UPLOAD -> "等待该室友上线同步"
                        DormMemberLocalSyncStatus.KEY_UNAVAILABLE -> "密钥未就绪，待同步"
                        DormMemberLocalSyncStatus.DECRYPT_FAILED -> "密文解密失败，请等待室友刷新"
                        DormMemberLocalSyncStatus.LOGIN_FAILED -> "登录失效，需室友刷新"
                    }
                    val statusColor = when (status) {
                        DormMemberLocalSyncStatus.DECRYPT_FAILED,
                        DormMemberLocalSyncStatus.LOGIN_FAILED -> MaterialTheme.colorScheme.error
                        DormMemberLocalSyncStatus.WAITING_UPLOAD,
                        DormMemberLocalSyncStatus.KEY_UNAVAILABLE -> Orange
                        else -> MaterialTheme.colorScheme.primary
                    }
                    val hasPendingKick = member.memberId in pendingKickTargetIds
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = member.displayName,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (member.role == DormRules.ROLE_OWNER) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "发起人",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Text(
                                text = "${member.maskedPhone} · $statusLabel",
                                fontSize = 12.sp,
                                color = statusColor
                            )
                        }
                        if (member.memberId != myMemberId && canStartKickVote) {
                            TextButton(
                                onClick = { onProposeKick(member) },
                                enabled = !isBusy && !hasPendingKick
                            ) {
                                Text(if (hasPendingKick) "投票中" else "投票移出", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DormEventsCard(events: List<io.starsign.app.data.dorm.DormEventDto>) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("寝室安全动态", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            events.take(15).forEachIndexed { idx, event ->
                key(event.eventId) {
                    if (idx > 0) Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "• ${event.summary}",
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = formatDormTimestamp(event.createdAtMs),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                }
            }
        }
    }
}
