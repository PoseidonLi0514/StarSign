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
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import io.starsign.app.ui.theme.Orange

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DormDashboardSection(
    uiState: DormUiState,
    remoteState: DormMeStateResponse,
    onRefresh: () -> Unit,
    onEditSettings: () -> Unit,
    onToggleLock: (isLocked: Boolean) -> Unit,
    onOpenCreateInvite: () -> Unit,
    onRevokeInvite: (inviteId: String) -> Unit,
    onApproveJoinRequest: (requestId: String) -> Unit,
    onRejectJoinRequest: (requestId: String, applicantName: String) -> Unit,
    onApproveNomination: (accountId: String) -> Unit,
    onRejectNomination: (accountId: String, displayName: String) -> Unit,
    onOpenPreImport: () -> Unit,
    onOpenNominate: () -> Unit,
    onKickMember: (DormMemberDto) -> Unit,
    onDeleteUnclaimedAccount: (DormAccountDto) -> Unit,
    onUpdateFacePreference: (isAttach: Boolean, selectedIds: List<String>) -> Unit,
    onOpenTransferOwner: () -> Unit,
    onRequestLeave: () -> Unit,
    onRequestDissolve: () -> Unit
) {
    val dorm = remoteState.dorm ?: return
    val isOwner = dorm.myRole == DormRules.ROLE_OWNER
    val isBusy = uiState.isActionBusy
    val accountsByOwner = remember(remoteState.accounts) {
        remoteState.accounts.mapNotNull { acc -> acc.ownerMemberId?.let { it to acc } }.toMap()
    }
    val unclaimedAccounts = remember(remoteState.accounts) {
        remoteState.accounts.filter { it.ownerMemberId.isNullOrBlank() }
    }
    var isEventsExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 卡片 1：寝室概览与同步状态
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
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
                            modifier = Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = dorm.dormName.ifBlank { "我的寝室" },
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(Modifier.width(8.dp))
                        RoleBadge(text = if (isOwner) "群主" else "成员")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isOwner) {
                            IconButton(onClick = onEditSettings, enabled = !isBusy) {
                                Icon(
                                    painterResource(R.drawable.ic_edit),
                                    contentDescription = "编辑寝室设置",
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        IconButton(onClick = onRefresh, enabled = !isBusy) {
                            Icon(
                                painterResource(R.drawable.ic_refresh_rounded),
                                contentDescription = "立即同步",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                val syncTimeText = formatDormTimestamp(uiState.localDormState.lastSyncTimestamp)
                    .ifBlank { "尚未同步" }
                val lockLabel = if (dorm.isLocked) "已锁定入寝" else "开放加入"
                Text(
                    text = "成员 ${dorm.memberCount} 人 · 共享账号 ${dorm.activeAccountCount}/${dorm.maxMembers} · $lockLabel",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "端到端自动静默同步 · 最近同步：$syncTimeText",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.76f)
                )
            }
        }

        if (uiState.isAccountMismatch) {
            CommonCardTip(
                icon = R.drawable.ic_triangle_alert,
                containerColor = Orange,
                contentColor = Color.Black,
                text = "当前登录的学习通主账号与加入寝室时的原账号不一致，已自动暂停本人凭据上报以防误覆盖。"
            )
        }

        if (!uiState.hasRoomKey) {
            CommonCardTip(
                icon = R.drawable.ic_triangle_alert,
                containerColor = Orange,
                contentColor = Color.Black,
                text = "本机缺少寝室加密密钥，无法解密室友账号。请让群主重新发送 SuperLink，或退出后重新加入寝室。"
            )
        }

        val failedCount = uiState.lastSyncReport?.failedAccounts?.size ?: 0
        if (failedCount > 0) {
            CommonCardTip(
                icon = R.drawable.ic_triangle_alert,
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                text = "最近一次同步有 $failedCount 个室友账号验证失败（可能是对方已改密码尚未刷新），点右上角刷新可重试。"
            )
        }

        // 卡片 2：群主邀请卡（SuperLink 二维码 / 作废 / 锁定开关）
        if (isOwner) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("邀请室友（SuperLink）", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "生成含端到端密钥的邀请链接与二维码，支持微信点击与扫码一步加入。",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    val activeInvite = remoteState.activeInvite
                    if (activeInvite != null) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                val modeText = if (activeInvite.requiresApproval) "需群主审批" else "免审批直进"
                                Text(
                                    text = "当前有效邀请：$modeText · 已用 ${activeInvite.usedCount}/${activeInvite.maxUses} 次",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.height(2.dp))
                                DormCountdownText(
                                    expiresAtMs = activeInvite.expiresAtMs,
                                    clockAnchor = uiState.serverClockAnchor,
                                    onExpired = onRefresh
                                ) { remain, _ ->
                                    Text(
                                        text = "剩余有效期：$remain（重新生成将自动作废旧链接）",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onOpenCreateInvite,
                            enabled = !isBusy && !dorm.isLocked && uiState.hasRoomKey,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(painterResource(R.drawable.ic_share), null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (activeInvite == null) "生成邀请链接 / 二维码" else "重新生成邀请")
                        }
                        if (activeInvite != null) {
                            OutlinedButton(
                                onClick = { onRevokeInvite(activeInvite.inviteId) },
                                enabled = !isBusy
                            ) {
                                Text("作废")
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("锁定入寝通道", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (dorm.isLocked) "已锁定，所有邀请链接已失效" else "锁定后将自动作废邀请并禁止新成员加入",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = dorm.isLocked,
                            onCheckedChange = { onToggleLock(it) },
                            enabled = !isBusy
                        )
                    }
                }
            }
        }

        // 卡片 3：群主待办审批卡（仅在有待审入群或成员推荐导入时显示）
        if (isOwner && (remoteState.pendingJoinRequests.isNotEmpty() || remoteState.pendingNominations.isNotEmpty())) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val totalTodo = remoteState.pendingJoinRequests.size + remoteState.pendingNominations.size
                    Text(
                        text = "群主待办审批（$totalTodo）",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )

                    remoteState.pendingJoinRequests.forEach { req ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "入群申请：${req.displayName}（${req.maskedPhone}）",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (req.hasFacePhotos) "已附带人脸照片 · 同意后直接入寝同步" else "未附带人脸照片 · 同意后直接入寝同步",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { onApproveJoinRequest(req.requestId) },
                                        enabled = !isBusy,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("同意加入")
                                    }
                                    OutlinedButton(
                                        onClick = { onRejectJoinRequest(req.requestId, req.displayName) },
                                        enabled = !isBusy,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("拒绝")
                                    }
                                }
                            }
                        }
                    }

                    remoteState.pendingNominations.forEach { nom ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "成员推荐导入：${nom.displayName}（${nom.maskedPhone}）",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "由 ${nom.uploadedByName} 从本地代签列表推荐 · 同意后全寝可用",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { onApproveNomination(nom.accountId) },
                                        enabled = !isBusy,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("同意导入")
                                    }
                                    OutlinedButton(
                                        onClick = { onRejectNomination(nom.accountId, nom.displayName) },
                                        enabled = !isBusy,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("拒绝")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 卡片 4：寝室成员与共享账号池
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(painterResource(R.drawable.ic_users_round), null, Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "成员与共享账号池",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = if (isOwner) onOpenPreImport else onOpenNominate,
                        enabled = !isBusy && uiState.hasRoomKey
                    ) {
                        Icon(painterResource(R.drawable.ic_user_round_plus), null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isOwner) "预导入室友" else "推荐本地室友", fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = "在线成员（${remoteState.members.size}）",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(6.dp))

                remoteState.members.forEachIndexed { index, member ->
                    key(member.memberId) {
                        if (index > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        val account = accountsByOwner[member.memberId]
                        val syncStatus = account?.let { uiState.accountSyncStatuses[it.accountId] }
                        val isSelf = member.memberId == uiState.myMemberId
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
                                    if (member.role == DormRules.ROLE_OWNER) {
                                        RoleBadge("群主")
                                    }
                                    if (isSelf) {
                                        RoleBadge("本人")
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                val faceLabel = if (account?.hasFacePhotos == true) "含人脸" else "无人脸"
                                val statusLabel = formatAccountSyncStatus(syncStatus, isSelf)
                                Text(
                                    text = "${member.maskedPhone} · $faceLabel · $statusLabel",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "托管待认领账号（${unclaimedAccounts.size}）",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = "已在全寝代签列表可用；本人日后入寝时凭手机号自动认领并接管更新。",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))

                    unclaimedAccounts.forEachIndexed { index, account ->
                        key(account.accountId) {
                            if (index > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                            val syncStatus = uiState.accountSyncStatuses[account.accountId]
                            val sourceLabel = if (account.sourceType == DormRules.SOURCE_NOMINATED) "成员推荐" else "群主预导入"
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
                                        RoleBadge("待认领")
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    val faceLabel = if (account.hasFacePhotos) "含人脸" else "无人脸"
                                    val statusLabel = formatAccountSyncStatus(syncStatus, isSelf = false)
                                    Text(
                                        text = "${account.maskedPhone} · $sourceLabel · $faceLabel · $statusLabel",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                }

                if (!isOwner && remoteState.pendingNominations.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val names = remoteState.pendingNominations.joinToString("、") { it.displayName }
                        Text(
                            text = "你推荐导入的室友（$names）正在等待群主审批。",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }

        // 卡片 5：本人人脸同步、最近动态与退寝/转让/解散
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text("共享本人人脸照片", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "修改密码或切换人脸后约 1.5 秒自动端到端加密同步，无需手动点上传。",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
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
                    Spacer(Modifier.height(8.dp))
                    if (uiState.availableSelfFaces.isEmpty()) {
                        Text(
                            text = "你尚未在本机保存个人人脸照片，可先在签到或设置页上传人脸后再开启同步。",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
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

                if (remoteState.events.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("最近动态（${remoteState.events.size}）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        if (remoteState.events.size > 4) {
                            TextButton(onClick = { isEventsExpanded = !isEventsExpanded }) {
                                Text(if (isEventsExpanded) "收起" else "展开全部", fontSize = 12.sp)
                            }
                        }
                    }
                    val shownEvents = if (isEventsExpanded) remoteState.events else remoteState.events.take(4)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        shownEvents.forEach { ev ->
                            Text(
                                text = "${formatDormTimestamp(ev.createdAtMs)} · ${ev.summary}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))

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
                            ) {
                                Text("转让群主", fontSize = 13.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = onRequestLeave,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(painterResource(R.drawable.ic_log_out), null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("退出寝室", fontSize = 13.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = onRequestDissolve,
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("解散寝室")
                    }
                } else {
                    OutlinedButton(
                        onClick = onRequestLeave,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(painterResource(R.drawable.ic_log_out), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("退出寝室", color = MaterialTheme.colorScheme.error)
                    }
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

private fun formatAccountSyncStatus(
    status: DormAccountLocalSyncStatus?,
    isSelf: Boolean
): String {
    if (isSelf || status == DormAccountLocalSyncStatus.SELF) return "本人主账号"
    return when (status) {
        DormAccountLocalSyncStatus.SYNCED -> "已同步至代签列表"
        DormAccountLocalSyncStatus.KEY_UNAVAILABLE -> "缺少寝室密钥"
        DormAccountLocalSyncStatus.DECRYPT_FAILED -> "解密失败"
        DormAccountLocalSyncStatus.LOGIN_FAILED -> "验密失败（待对方刷新）"
        null -> "等待同步"
    }
}
