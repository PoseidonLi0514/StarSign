package io.starsign.app.feature.dorm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.R
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.components.CommonCardTip
import io.starsign.app.data.dorm.DormAccountDto
import io.starsign.app.data.dorm.DormAccountLocalSyncStatus
import io.starsign.app.data.dorm.DormMeStateResponse
import io.starsign.app.data.dorm.DormMemberDto
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.data.dorm.DormSummaryDto
import io.starsign.app.ui.theme.Orange

@Composable
internal fun DormDashboardSection(
    uiState: DormUiState,
    remoteState: DormMeStateResponse,
    onRefresh: () -> Unit,
    onEditSettings: () -> Unit,
    onToggleLock: (Boolean) -> Unit,
    onOpenCreateInvite: () -> Unit,
    onRevokeInvite: (String) -> Unit,
    onApproveJoinRequest: (String) -> Unit,
    onRejectJoinRequest: (String, String) -> Unit,
    onApproveNomination: (String) -> Unit,
    onRejectNomination: (String, String) -> Unit,
    onOpenPreImport: () -> Unit,
    onOpenNominate: () -> Unit,
    onKickMember: (DormMemberDto) -> Unit,
    onDeleteUnclaimedAccount: (DormAccountDto) -> Unit,
    onUpdateFacePreference: (Boolean, List<String>) -> Unit,
    onOpenTransferOwner: () -> Unit,
    onRequestLeave: () -> Unit,
    onRequestDissolve: () -> Unit
) {
    val dorm = remoteState.dorm ?: return
    val isOwner = dorm.myRole == DormRules.ROLE_OWNER
    val isBusy = uiState.isActionBusy

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        DormOverviewCard(
            dorm = dorm,
            isOwner = isOwner,
            isBusy = isBusy,
            lastSyncTimestamp = uiState.localDormState.lastSyncTimestamp,
            onEditSettings = onEditSettings,
            onRefresh = onRefresh
        )

        DormWarningBanners(uiState = uiState)

        if (isOwner && (remoteState.pendingJoinRequests.isNotEmpty() || remoteState.pendingNominations.isNotEmpty())) {
            DormOwnerTodoCard(
                remoteState = remoteState,
                isBusy = isBusy,
                onApproveJoinRequest = onApproveJoinRequest,
                onRejectJoinRequest = onRejectJoinRequest,
                onApproveNomination = onApproveNomination,
                onRejectNomination = onRejectNomination
            )
        }

        if (isOwner) {
            DormOwnerInviteCard(
                dorm = dorm,
                remoteState = remoteState,
                clockAnchor = uiState.serverClockAnchor,
                hasRoomKey = uiState.hasRoomKey,
                isBusy = isBusy,
                onRefresh = onRefresh,
                onOpenCreateInvite = onOpenCreateInvite,
                onRevokeInvite = onRevokeInvite,
                onToggleLock = onToggleLock
            )
        }

        DormMembersCard(
            dorm = dorm,
            uiState = uiState,
            remoteState = remoteState,
            isOwner = isOwner,
            isBusy = isBusy,
            onOpenPreImport = onOpenPreImport,
            onOpenNominate = onOpenNominate,
            onKickMember = onKickMember,
            onDeleteUnclaimedAccount = onDeleteUnclaimedAccount
        )

        DormSelfFaceCard(
            uiState = uiState,
            isBusy = isBusy,
            onUpdateFacePreference = onUpdateFacePreference
        )

        DormSignLeaderboardCard(
            uiState = uiState,
            remoteState = remoteState
        )

        DormFooterActionsCard(
            remoteState = remoteState,
            isOwner = isOwner,
            isBusy = isBusy,
            onOpenTransferOwner = onOpenTransferOwner,
            onRequestLeave = onRequestLeave,
            onRequestDissolve = onRequestDissolve
        )

        Text(
            text = "数据经本地端到端加密同步",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun DormOverviewCard(
    dorm: DormSummaryDto,
    isOwner: Boolean,
    isBusy: Boolean,
    lastSyncTimestamp: Long,
    onEditSettings: () -> Unit,
    onRefresh: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        painterResource(R.drawable.ic_dorm_house),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = dorm.dormName.ifBlank { "我的寝室" },
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.width(6.dp))
                    RoleBadge(text = if (isOwner) "群主" else "成员")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isOwner) {
                        IconButton(onClick = onEditSettings, enabled = !isBusy) {
                            Icon(
                                painterResource(R.drawable.ic_edit),
                                contentDescription = "寝室设置",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    IconButton(onClick = onRefresh, enabled = !isBusy) {
                        Icon(
                            painterResource(R.drawable.ic_refresh_rounded),
                            contentDescription = "刷新",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            val syncTimeText = formatDormTimestamp(lastSyncTimestamp)
            val unclaimedCount = (dorm.activeAccountCount - dorm.memberCount).coerceAtLeast(0)
            val metaParts = buildList {
                if (unclaimedCount > 0) {
                    add("已入群 ${dorm.memberCount} 人 · 托管 $unclaimedCount 人（${dorm.activeAccountCount}/${dorm.maxMembers}）")
                } else {
                    add("${dorm.memberCount}/${dorm.maxMembers} 人")
                }
                if (dorm.isLocked) add("已锁定")
                if (syncTimeText.isNotEmpty()) add("更新于 $syncTimeText")
            }
            Text(
                text = metaParts.joinToString(" · "),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
            )
        }
    }
}

@Composable
private fun DormWarningBanners(uiState: DormUiState) {
    if (uiState.isAccountMismatch) {
        CommonCardTip(
            icon = R.drawable.ic_triangle_alert,
            containerColor = Orange,
            contentColor = Color.Black,
            text = "当前账号与入寝账号不一致，已暂停本人同步。"
        )
    }

    if (!uiState.hasRoomKey) {
        CommonCardTip(
            icon = R.drawable.ic_triangle_alert,
            containerColor = Orange,
            contentColor = Color.Black,
            text = "本机缺少寝室密钥，请让群主重发邀请或退寝重加。"
        )
    }

    val failedCount = uiState.lastSyncReport?.failedAccounts?.size ?: 0
    if (failedCount > 0) {
        CommonCardTip(
            icon = R.drawable.ic_triangle_alert,
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            text = "有 $failedCount 个室友账号同步失败，可点右上角重试。"
        )
    }
}

@Composable
private fun DormOwnerTodoCard(
    remoteState: DormMeStateResponse,
    isBusy: Boolean,
    onApproveJoinRequest: (String) -> Unit,
    onRejectJoinRequest: (String, String) -> Unit,
    onApproveNomination: (String) -> Unit,
    onRejectNomination: (String, String) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val totalTodo = remoteState.pendingJoinRequests.size + remoteState.pendingNominations.size
            Text(
                text = "待审批（$totalTodo）",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )

            remoteState.pendingJoinRequests.forEach { req ->
                key(req.requestId) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "${req.displayName}（${req.maskedPhone}）申请加入",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onApproveJoinRequest(req.requestId) },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f)
                                ) { Text("同意") }
                                OutlinedButton(
                                    onClick = { onRejectJoinRequest(req.requestId, req.displayName) },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f)
                                ) { Text("拒绝") }
                            }
                        }
                    }
                }
            }

            remoteState.pendingNominations.forEach { nom ->
                key(nom.accountId) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "${nom.uploadedByName} 推荐导入 ${nom.displayName}（${nom.maskedPhone}）",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onApproveNomination(nom.accountId) },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f)
                                ) { Text("同意") }
                                OutlinedButton(
                                    onClick = { onRejectNomination(nom.accountId, nom.displayName) },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f)
                                ) { Text("拒绝") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DormMembersCard(
    dorm: DormSummaryDto,
    uiState: DormUiState,
    remoteState: DormMeStateResponse,
    isOwner: Boolean,
    isBusy: Boolean,
    onOpenPreImport: () -> Unit,
    onOpenNominate: () -> Unit,
    onKickMember: (DormMemberDto) -> Unit,
    onDeleteUnclaimedAccount: (DormAccountDto) -> Unit
) {
    val accountsByOwner = remember(remoteState.accounts) {
        remoteState.accounts.mapNotNull { acc -> acc.ownerMemberId?.let { it to acc } }.toMap()
    }
    val unclaimedAccounts = remember(remoteState.accounts) {
        remoteState.accounts.filter { it.ownerMemberId == null }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(painterResource(R.drawable.ic_users_round), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "成员（${dorm.activeAccountCount}/${dorm.maxMembers}）",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = if (isOwner) onOpenPreImport else onOpenNominate,
                    enabled = !isBusy && uiState.hasRoomKey
                ) {
                    Icon(painterResource(R.drawable.ic_user_round_plus), null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isOwner) "导入室友" else "推荐室友", fontSize = 13.sp)
                }
            }

            Spacer(Modifier.height(4.dp))

            remoteState.members.forEachIndexed { index, member ->
                key(member.memberId) {
                    if (index > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                    val account = accountsByOwner[member.memberId]
                    val syncStatus = account?.let { uiState.accountSyncStatuses[it.accountId] }
                    val isSelf = member.memberId == uiState.myMemberId
                    val errorLabel = formatAbnormalSyncStatus(syncStatus, isSelf)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = member.displayName,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (member.role == DormRules.ROLE_OWNER) RoleBadge("群主")
                                if (isSelf) RoleBadge("本人")
                            }
                            val detailText = buildList {
                                add(member.maskedPhone)
                                if (account?.hasFacePhotos == true) add("含人脸")
                                if (errorLabel != null) add(errorLabel)
                            }.joinToString(" · ")
                            Text(
                                text = detailText,
                                fontSize = 12.sp,
                                color = if (errorLabel != null) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        if (isOwner && !isSelf) {
                            TextButton(
                                onClick = { onKickMember(member) },
                                enabled = !isBusy
                            ) {
                                Text("移出", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            if (unclaimedAccounts.isNotEmpty()) {
                if (remoteState.members.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                }
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                    Text(
                        text = "托管代签账号 · 未入群（${unclaimedAccounts.size} 人）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "仅供已入群成员代签；对方需通过邀请链接加入后才能在自己手机看到寝室",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                    )
                }
            }

            unclaimedAccounts.forEachIndexed { index, account ->
                key(account.accountId) {
                    if (index > 0) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                    }
                    val syncStatus = uiState.accountSyncStatuses[account.accountId]
                    val errorLabel = formatAbnormalSyncStatus(syncStatus, isSelf = false)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = account.displayName,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                RoleBadge("未入群")
                            }
                            val detailText = buildList {
                                add(account.maskedPhone)
                                if (account.hasFacePhotos) add("含人脸")
                                if (errorLabel != null) add(errorLabel)
                            }.joinToString(" · ")
                            Text(
                                text = detailText,
                                fontSize = 12.sp,
                                color = if (errorLabel != null) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        if (isOwner) {
                            TextButton(
                                onClick = { onDeleteUnclaimedAccount(account) },
                                enabled = !isBusy
                            ) {
                                Text("移除", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            if (!isOwner && remoteState.pendingNominations.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "已推荐 ${remoteState.pendingNominations.size} 位室友，等待群主确认",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun DormOwnerInviteCard(
    dorm: DormSummaryDto,
    remoteState: DormMeStateResponse,
    clockAnchor: DormServerClockAnchor?,
    hasRoomKey: Boolean,
    isBusy: Boolean,
    onRefresh: () -> Unit,
    onOpenCreateInvite: () -> Unit,
    onRevokeInvite: (String) -> Unit,
    onToggleLock: (Boolean) -> Unit
) {
    val activeInvite = remoteState.activeInvite
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (activeInvite != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        DormCountdownText(
                            expiresAtMs = activeInvite.expiresAtMs,
                            clockAnchor = clockAnchor,
                            onExpired = onRefresh
                        ) { remain, _ ->
                            Text(
                                text = "邀请有效 · ${activeInvite.usedCount}/${activeInvite.maxUses} 次 · 剩余 $remain",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        TextButton(
                            onClick = { onRevokeInvite(activeInvite.inviteId) },
                            enabled = !isBusy
                        ) {
                            Text("作废", fontSize = 12.sp)
                        }
                    }
                }
            }

            Button(
                onClick = onOpenCreateInvite,
                enabled = !isBusy && !dorm.isLocked && hasRoomKey,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(painterResource(R.drawable.ic_share), null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (activeInvite == null) "邀请室友" else "重新生成邀请")
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("锁定加入", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Switch(
                    checked = dorm.isLocked,
                    onCheckedChange = { onToggleLock(it) },
                    enabled = !isBusy
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DormSelfFaceCard(
    uiState: DormUiState,
    isBusy: Boolean,
    onUpdateFacePreference: (Boolean, List<String>) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            val isAttach = if (uiState.localDormState.isFacePreferenceInitialized) {
                uiState.localDormState.isAttachFacePhotos
            } else {
                true
            }
            val validFaceIdSet = remember(uiState.availableSelfFaces) {
                uiState.availableSelfFaces.mapTo(HashSet()) { it.objectId }
            }
            val selectedSet = remember(
                uiState.localDormState.isFacePreferenceInitialized,
                uiState.localDormState.selectedFaceObjectIdsList,
                validFaceIdSet,
                uiState.availableSelfFaces
            ) {
                if (uiState.localDormState.isFacePreferenceInitialized) {
                    uiState.localDormState.selectedFaceObjectIdsList
                        .filter { it in validFaceIdSet }
                        .take(ChaoxingFaceHelper.MAX_FACE_IMAGES)
                        .toSet()
                } else {
                    uiState.availableSelfFaces.take(ChaoxingFaceHelper.MAX_FACE_IMAGES).map { it.objectId }.toSet()
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("共享我的人脸", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Switch(
                    checked = isAttach,
                    onCheckedChange = { checked ->
                        val currentIds = selectedSet.toList().ifEmpty {
                            if (checked) {
                                uiState.availableSelfFaces.take(ChaoxingFaceHelper.MAX_FACE_IMAGES).map { it.objectId }
                            } else {
                                emptyList()
                            }
                        }
                        onUpdateFacePreference(checked, currentIds)
                    },
                    enabled = !isBusy && !uiState.isAccountMismatch
                )
            }

            if (isAttach) {
                if (uiState.availableSelfFaces.isEmpty()) {
                    Text(
                        text = "本机暂无人脸照片",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        uiState.availableSelfFaces.forEach { face ->
                            key(face.objectId) {
                                val isSelected = face.objectId in selectedSet
                                FilterChip(
                                    selected = isSelected,
                                    enabled = !isBusy && !uiState.isAccountMismatch,
                                    onClick = {
                                        val next = if (isSelected) {
                                            selectedSet - face.objectId
                                        } else {
                                            (selectedSet + face.objectId).take(ChaoxingFaceHelper.MAX_FACE_IMAGES).toSet()
                                        }
                                        onUpdateFacePreference(true, next.toList())
                                    },
                                    label = { Text(face.label, fontSize = 12.sp) }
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
private fun DormFooterActionsCard(
    remoteState: DormMeStateResponse,
    isOwner: Boolean,
    isBusy: Boolean,
    onOpenTransferOwner: () -> Unit,
    onRequestLeave: () -> Unit,
    onRequestDissolve: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            if (isOwner) {
                val hasOtherMembers = remoteState.members.size > 1
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (hasOtherMembers) {
                        OutlinedButton(
                            onClick = onOpenTransferOwner,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("转让群主", fontSize = 13.sp) }
                    }
                    OutlinedButton(
                        onClick = onRequestLeave,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) { Text("退出寝室", fontSize = 13.sp) }
                    if (!hasOtherMembers) {
                        OutlinedButton(
                            onClick = onRequestDissolve,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("解散寝室", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
                    }
                }
                if (hasOtherMembers) {
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = onRequestDissolve,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("解散寝室", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    }
                }
            } else {
                OutlinedButton(
                    onClick = onRequestLeave,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("退出寝室", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun RoleBadge(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

private fun formatAbnormalSyncStatus(
    status: DormAccountLocalSyncStatus?,
    isSelf: Boolean
): String? {
    if (isSelf || status == DormAccountLocalSyncStatus.SELF || status == DormAccountLocalSyncStatus.SYNCED || status == null) {
        return null
    }
    return when (status) {
        DormAccountLocalSyncStatus.KEY_UNAVAILABLE -> "缺少密钥"
        DormAccountLocalSyncStatus.DECRYPT_FAILED -> "解密失败"
        DormAccountLocalSyncStatus.LOGIN_FAILED -> "同步失败"
        DormAccountLocalSyncStatus.SELF, DormAccountLocalSyncStatus.SYNCED -> null
    }
}
