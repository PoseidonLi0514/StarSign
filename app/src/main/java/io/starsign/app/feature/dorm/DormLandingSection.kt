package io.starsign.app.feature.dorm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.BuildConfig
import io.starsign.app.R
import io.starsign.app.components.CommonCardTip
import io.starsign.app.data.dorm.DormServerConfigStatus
import io.starsign.app.data.dorm.DormSuperLink
import io.starsign.app.ui.theme.Orange

@Composable
internal fun DormLandingSection(
    serverConfigStatus: DormServerConfigStatus,
    isBusy: Boolean,
    errorMessage: String?,
    clipboardInvite: DormClipboardInviteBanner?,
    onAcceptClipboardInvite: (DormSuperLink.ParsedDormInvite) -> Unit,
    onDismissClipboardInvite: () -> Unit,
    onCreateDorm: () -> Unit,
    onScanInvite: () -> Unit,
    onPasteInvite: () -> Unit,
    onRetryRefresh: () -> Unit
) {
    val isServerReady = serverConfigStatus == DormServerConfigStatus.READY

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!isServerReady) {
            val configTip = when (serverConfigStatus) {
                DormServerConfigStatus.UNCONFIGURED -> if (BuildConfig.DEBUG) {
                    "当前调试包未配置寝室同步服务端地址（local.properties 中需配置 dorm.endpoint），请参考 server/dorm-sync/README.md。"
                } else {
                    "当前安装包暂未启用寝室同步服务端，请联系发布者确认服务端配置。"
                }

                DormServerConfigStatus.MISCONFIGURED -> if (BuildConfig.DEBUG) {
                    "寝室同步服务端地址或证书配置无效（仅支持 HTTPS 及合法 X.509 证书），请检查 local.properties。"
                } else {
                    "寝室同步服务端配置异常，请联系发布者检查更新。"
                }

                DormServerConfigStatus.READY -> ""
            }
            CommonCardTip(
                icon = R.drawable.ic_triangle_alert,
                containerColor = Orange,
                contentColor = Color.Black,
                text = configTip
            )
        }

        if (isServerReady && !errorMessage.isNullOrBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = onRetryRefresh, enabled = !isBusy) {
                        Text("重试")
                    }
                }
            }
        }

        if (isServerReady && clipboardInvite != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_sparkles),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = clipboardInvite.sourceHint,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = onDismissClipboardInvite, enabled = !isBusy) {
                            Text("忽略")
                        }
                        Button(
                            onClick = { onAcceptClipboardInvite(clipboardInvite.parsed) },
                            enabled = !isBusy
                        ) {
                            Text("加入")
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onCreateDorm,
                    enabled = isServerReady && !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(painterResource(R.drawable.ic_user_round_plus), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("创建寝室")
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onScanInvite,
                        enabled = isServerReady && !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(painterResource(R.drawable.ic_scan_qr_code), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("扫码加入")
                    }
                    OutlinedButton(
                        onClick = onPasteInvite,
                        enabled = isServerReady && !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(painterResource(R.drawable.ic_link), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("粘贴链接")
                    }
                }
            }
        }

        Text(
            text = "账号与人脸经本地端到端加密同步，服务器不存明文",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}
