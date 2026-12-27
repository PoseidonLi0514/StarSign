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
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "等待群主同意",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Spacer(Modifier.height(6.dp))
                DormCountdownText(
                    expiresAtMs = pendingRequest.expiresAtMs,
                    clockAnchor = clockAnchor,
                    onExpired = onRefresh
                ) { remain, isExpired ->
                    val dormLabel = pendingRequest.dormName.ifBlank { "寝室" }
                    Text(
                        text = if (isExpired) "$dormLabel · 申请已过期" else "$dormLabel · 剩余 $remain",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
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
                Text("刷新")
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
