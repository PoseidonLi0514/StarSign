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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.R
import io.starsign.app.data.dorm.DormMyPendingRequestDto

@Composable
internal fun DormPendingSection(
    pendingRequest: DormMyPendingRequestDto,
    clockAnchor: DormServerClockAnchor?,
    isBusy: Boolean,
    onRefresh: () -> Unit,
    onCancelRequest: (requestId: String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painterResource(R.drawable.ic_clock_fading),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "等待群主审批入寝",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "目标寝室：${pendingRequest.dormName.ifBlank { "寝室" }}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "你的加密账号已随申请提交。群主点击同意后将自动连通并完成同步，无需再次操作。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.9f)
                )
                Spacer(Modifier.height(10.dp))
                DormCountdownText(
                    expiresAtMs = pendingRequest.expiresAtMs,
                    clockAnchor = clockAnchor,
                    onExpired = onRefresh
                ) { remain, isExpired ->
                    Text(
                        text = if (isExpired) "申请已超时，正在同步最新状态…" else "申请有效剩余：$remain（页面每 5 秒自动刷新）",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onRefresh,
                enabled = !isBusy,
                modifier = Modifier.weight(1f)
            ) {
                Icon(painterResource(R.drawable.ic_refresh_rounded), null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("立即刷新")
            }
            OutlinedButton(
                onClick = { onCancelRequest(pendingRequest.requestId) },
                enabled = !isBusy,
                modifier = Modifier.weight(1f)
            ) {
                Text("撤回申请")
            }
        }
    }
}
