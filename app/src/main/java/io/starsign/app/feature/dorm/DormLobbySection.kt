package io.starsign.app.feature.dorm

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.data.dorm.DormMemberDto
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.data.dorm.DormSnapshotDto
import io.starsign.app.datastore.ChaoxingFaceRecognitionImage
import io.starsign.app.feature.otheruser.OtherUserPhotoSection

@Composable
internal fun DormLobbySection(
    dorm: DormSnapshotDto,
    myMemberId: String,
    serverTimeAnchor: DormServerTimeAnchor?,
    isBusy: Boolean,
    facePhotos: List<ChaoxingFaceRecognitionImage>,
    selectedFaceIds: Set<String>,
    isAttachFacePhotos: Boolean,
    faceImageModel: (String) -> Any?,
    onAttachFaceChange: (Boolean) -> Unit,
    onToggleFaceId: (String) -> Unit,
    onKickMember: (DormMemberDto) -> Unit,
    onSealLobby: () -> Unit,
    onRequestLeaveOrCancelLobby: (isOwner: Boolean) -> Unit,
    onManualRefresh: () -> Unit
) {
    val isOwner = dorm.ownerMemberId == myMemberId
    val expiresAtMs = dorm.lobbyExpiresAtMs ?: 0L
    var isLobbyExpired by remember(dorm.dormId, expiresAtMs) {
        val initialNowMs = computeCalibratedServerTimeMs(
            anchor = serverTimeAnchor,
            elapsedRealtimeNowMs = SystemClock.elapsedRealtime(),
            fallbackWallClockMs = System.currentTimeMillis()
        )
        mutableStateOf(expiresAtMs > 0L && initialNowMs >= expiresAtMs)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer
            )
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "${dorm.dormName} · 面对面建寝大厅",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = dorm.lobbyCode.orEmpty().chunked(3).joinToString(" "),
                    fontSize = 36.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 6.sp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(6.dp))
                DormCountdownScope(
                    expiresAtMs = expiresAtMs,
                    serverTimeAnchor = serverTimeAnchor,
                    onExpired = { isLobbyExpired = true }
                ) { countdown, isExpiredNow ->
                    Text(
                        text = if (isExpiredNow) {
                            "建寝码已超时，请重新创建"
                        } else {
                            "剩余有效时间：$countdown · 上限 ${dorm.maxMembers} 人"
                        },
                        fontSize = 13.sp,
                        color = if (isExpiredNow) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        }
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "大厅确认前不会交换任何账号数据，请肉眼核对下方名单确认无陌生人",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                )
            }
        }

        // 当前大厅成员列表
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "已进入大厅（${dorm.members.size} / ${dorm.maxMembers}）",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(onClick = onManualRefresh, enabled = !isBusy) {
                        Text("刷新名单")
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                dorm.members.forEachIndexed { index, member ->
                    key(member.memberId) {
                        if (index > 0) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            )
                        }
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
                                    if (member.memberId == myMemberId) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "（我）",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                    }
                                }
                                Text(
                                    text = member.maskedPhone,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isOwner && member.memberId != myMemberId) {
                                TextButton(
                                    onClick = { onKickMember(member) },
                                    enabled = !isBusy,
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error
                                    )
                                ) {
                                    Text("移除")
                                }
                            }
                        }
                    }
                }
            }
        }

        // 本人同步人脸照片设置（建寝确认时生效）
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    text = "我的同步范围设置（仅同步本人主账号）",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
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
        }

        if (isOwner) {
            Button(
                onClick = onSealLobby,
                enabled = !isBusy && !isLobbyExpired && dorm.members.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (dorm.members.size == 1) {
                        "先建寝室（稍后扫码补录室友）"
                    } else {
                        "确认以上 ${dorm.members.size} 人无误，立即建寝并同步"
                    }
                )
            }
            OutlinedButton(
                onClick = { onRequestLeaveOrCancelLobby(true) },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) {
                Text("取消本次建寝")
            }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            ) {
                Text(
                    text = "等待发起人核对上方名单并确认建寝；确认后系统会自动端到端加密同步寝室账号池。",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
            OutlinedButton(
                onClick = { onRequestLeaveOrCancelLobby(false) },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("退出大厅")
            }
        }
    }
}
